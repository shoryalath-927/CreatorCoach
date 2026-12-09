package com.creatorcoach.web;

import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.instagram.InstagramClient;
import com.creatorcoach.instagram.InstagramModels;
import com.creatorcoach.repo.IgAccountRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;

/** Dev-only endpoint for injecting a pre-generated Instagram access token. Never active in production. */
@RestController
@RequestMapping("/api/dev")
@Profile("dev")
public class DevController {

    private final InstagramClient instagram;
    private final IgAccountRepository accounts;

    public DevController(InstagramClient instagram, IgAccountRepository accounts) {
        this.instagram = instagram;
        this.accounts = accounts;
    }

    record TokenRequest(String token, String igUserId, String username, String accountType) {}

    @PostMapping("/inject-token")
    @Transactional
    public ResponseEntity<?> injectToken(@RequestBody TokenRequest req) {
        if (req.token() == null || req.token().isBlank()) {
            return ResponseEntity.badRequest().body("token is required");
        }

        String userId = req.igUserId();
        String username = req.username();
        String accountType = req.accountType();
        Long followers = null;
        Long mediaCount = null;

        // Try to fetch profile from Instagram API; fall back to request fields if it fails
        try {
            InstagramModels.Profile profile = instagram.me(req.token(), null);
            userId = profile.userId() != null ? profile.userId() : userId;
            username = profile.username() != null ? profile.username() : username;
            accountType = profile.accountType() != null ? profile.accountType() : accountType;
            followers = profile.followersCount();
            mediaCount = profile.mediaCount();
        } catch (Exception e) {
            if (userId == null || userId.isBlank()) {
                return ResponseEntity.badRequest()
                        .body("Could not fetch profile (" + e.getMessage() + "). Provide igUserId manually.");
            }
        }

        if (userId == null || userId.isBlank()) {
            return ResponseEntity.badRequest().body("igUserId is required (could not determine from token)");
        }

        final String finalUserId = userId;
        final String finalUsername = username;
        final String finalAccountType = accountType != null ? accountType : "BUSINESS";
        final Long finalFollowers = followers;
        final Long finalMediaCount = mediaCount;
        Instant now = Instant.now();
        IgAccount acc = accounts.findByIgUserId(finalUserId).orElseGet(() -> {
            IgAccount a = new IgAccount();
            a.setIgUserId(finalUserId);
            a.setConnectedAt(now);
            return a;
        });
        acc.setUsername(finalUsername);
        acc.setAccountType(finalAccountType);
        acc.setFollowersCount(finalFollowers);
        acc.setMediaCount(finalMediaCount);
        acc.setAccessToken(req.token());
        acc.setTokenExpiresAt(null);
        acc.setTokenRefreshedAt(now);
        accounts.save(acc);

        return ResponseEntity.ok("Account @" + acc.getUsername() + " (id=" + acc.getId() + ") saved. Visit /accounts/" + acc.getId());
    }
}
