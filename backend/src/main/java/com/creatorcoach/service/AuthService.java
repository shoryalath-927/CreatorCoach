package com.creatorcoach.service;

import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.instagram.InstagramClient;
import com.creatorcoach.instagram.InstagramModels.*;
import com.creatorcoach.repo.IgAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Instagram Login flow: authorize -> code -> short-lived token -> long-lived token (~60 days) -> refresh.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final Duration STATE_TTL = Duration.ofMinutes(10);

    private final InstagramClient instagram;
    private final IgAccountRepository accounts;
    private final SecureRandom random = new SecureRandom();

    /** CSRF state values. In-memory is fine for one instance; move to Redis when you scale out. */
    private final Map<String, Instant> pendingStates = new ConcurrentHashMap<>();

    public AuthService(InstagramClient instagram, IgAccountRepository accounts) {
        this.instagram = instagram;
        this.accounts = accounts;
    }

    public URI startLogin() {
        Instant now = Instant.now();
        pendingStates.entrySet().removeIf(e -> e.getValue().isBefore(now));
        byte[] buf = new byte[24];
        random.nextBytes(buf);
        String state = Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
        pendingStates.put(state, now.plus(STATE_TTL));
        return instagram.authorizeUrl(state);
    }

    @Transactional
    public IgAccount completeLogin(String code, String state) {
        Instant expires = state == null ? null : pendingStates.remove(state);
        if (expires == null || expires.isBefore(Instant.now())) {
            throw new IllegalArgumentException("Login link expired or invalid. Please try connecting again.");
        }
        // Instagram appends "#_" to the code in the redirect
        String cleanCode = code.endsWith("#_") ? code.substring(0, code.length() - 2) : code;

        InstagramClient.LoginResult login = instagram.login(cleanCode);
        Profile profile = login.profile();

        if (profile.accountType() != null
                && !"BUSINESS".equalsIgnoreCase(profile.accountType())
                && !"MEDIA_CREATOR".equalsIgnoreCase(profile.accountType())) {
            throw new IllegalArgumentException("This Instagram account is " + profile.accountType()
                    + ". Switch it to a Creator or Business account in Instagram settings, then connect again.");
        }

        Instant now = Instant.now();
        IgAccount acc = accounts.findByIgUserId(profile.userId()).orElseGet(() -> {
            IgAccount a = new IgAccount();
            a.setIgUserId(profile.userId());
            a.setConnectedAt(now);
            return a;
        });
        acc.setUsername(profile.username());
        acc.setAccountType(profile.accountType());
        acc.setFollowersCount(profile.followersCount());
        acc.setMediaCount(profile.mediaCount());
        acc.setAccessToken(login.accessToken());
        acc.setTokenExpiresAt(login.expiresAt()); // null = never expires (business system-user token)
        acc.setTokenRefreshedAt(now);
        return accounts.save(acc);
    }

    /** Long-lived tokens last ~60 days and can be refreshed once they are at least 24h old. */
    @Scheduled(cron = "${app.jobs.token-refresh-cron}", zone = "${app.display-zone}")
    @Transactional
    public void refreshExpiringTokens() {
        Instant soon = Instant.now().plus(Duration.ofDays(15));
        for (IgAccount acc : accounts.findByTokenExpiresAtBefore(soon)) {
            if (acc.getTokenRefreshedAt() != null
                    && acc.getTokenRefreshedAt().isAfter(Instant.now().minus(Duration.ofHours(24)))) {
                continue;
            }
            try {
                LongLivedToken t = instagram.refreshLongLived(acc.getAccessToken());
                acc.setAccessToken(t.accessToken());
                acc.setTokenExpiresAt(t.expiresInSeconds() > 0 ? Instant.now().plusSeconds(t.expiresInSeconds()) : null);
                acc.setTokenRefreshedAt(Instant.now());
                log.info("Refreshed token for @{}", acc.getUsername());
            } catch (InstagramApiException e) {
                acc.setLastSyncError("Token refresh failed: " + e.getMessage());
                log.warn("Token refresh failed for @{}: {}", acc.getUsername(), e.getMessage());
            }
        }
    }
}
