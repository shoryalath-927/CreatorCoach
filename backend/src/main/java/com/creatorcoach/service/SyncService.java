package com.creatorcoach.service;

import com.creatorcoach.config.AppProperties;
import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.domain.IgFollowerHour;
import com.creatorcoach.domain.IgReel;
import com.creatorcoach.domain.IgReelSnapshot;
import com.creatorcoach.instagram.InstagramClient;
import com.creatorcoach.instagram.InstagramModels.*;
import com.creatorcoach.repo.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Pulls reels and their metrics from Instagram and stores time-stamped snapshots.
 *
 * Section 2: runs ffprobe on media_url after first sync of a reel to get precise duration.
 * Section 3: captures follows, profile_visits, CTA comment counts.
 */
@Service
public class SyncService {

    private static final Logger log = LoggerFactory.getLogger(SyncService.class);

    public record SyncResult(int reelsSeen, int newReels, int snapshotsTaken, String error) {}

    private final InstagramClient instagram;
    private final IgAccountRepository accounts;
    private final IgReelRepository reels;
    private final IgReelSnapshotRepository snapshots;
    private final IgFollowerHourRepository followerHours;
    private final FfprobeService ffprobe;
    private final int[] checkpoints;

    public SyncService(InstagramClient instagram, IgAccountRepository accounts, IgReelRepository reels,
                       IgReelSnapshotRepository snapshots, IgFollowerHourRepository followerHours,
                       FfprobeService ffprobe, AppProperties props) {
        this.instagram = instagram;
        this.accounts = accounts;
        this.reels = reels;
        this.snapshots = snapshots;
        this.followerHours = followerHours;
        this.ffprobe = ffprobe;
        this.checkpoints = props.sync().checkpointsHours();
    }

    @Transactional
    public SyncResult syncAccount(Long accountId) {
        IgAccount acc = accounts.findById(accountId).orElseThrow(() -> new NotFoundException("Account not found"));
        if (acc.getAccessToken() == null)
            throw new IllegalStateException("Instagram token is unavailable — please reconnect your account.");

        int seen = 0, created = 0, taken = 0;
        try {
            Profile p = instagram.me(acc.getAccessToken(), acc.getIgUserId());
            acc.setFollowersCount(p.followersCount());
            acc.setMediaCount(p.mediaCount());
            acc.setUsername(p.username());

            Instant now = Instant.now();
            for (Media m : instagram.listReels(acc.getAccessToken(), acc.getIgUserId())) {
                seen++;
                Optional<IgReel> existing = reels.findByMediaId(m.id());
                IgReel reel = existing.orElseGet(IgReel::new);
                boolean isNew = existing.isEmpty();
                if (isNew) {
                    reel.setAccount(acc);
                    reel.setMediaId(m.id());
                    reel.setFollowersAtPost(p.followersCount()); // Section 3: for follows delta fallback
                    created++;
                }
                reel.setCaption(m.caption());
                reel.setPostedAt(m.timestamp());
                reel.setPermalink(m.permalink());
                reel.setThumbnailUrl(m.thumbnailUrl());
                // Section 2: refresh stored media_url for ffprobe backfill
                if (m.mediaUrl() != null) reel.setMediaUrl(m.mediaUrl());
                reels.save(reel);

                // Section 2: probe duration via ffprobe the first time (or if only manual source)
                probeDurationIfNeeded(reel, m.mediaUrl());

                Optional<IgReelSnapshot> last = snapshots.findTopByReelIdOrderByTakenAtDesc(reel.getId());
                if (isSnapshotDue(reel, last, now)) {
                    takeSnapshot(acc, reel, now);
                    taken++;
                }
            }
            acc.setLastSyncedAt(now);
            acc.setLastSyncError(null);
            return new SyncResult(seen, created, taken, null);
        } catch (InstagramApiException e) {
            String msg = truncate(e.getMessage());
            acc.setLastSyncError(msg);
            log.warn("Sync failed for @{}: {}", acc.getUsername(), msg);
            return new SyncResult(seen, created, taken, msg);
        }
    }

    @Transactional
    public IgReelSnapshot snapshotNow(Long reelId) {
        IgReel reel = reels.findById(reelId).orElseThrow(() -> new NotFoundException("Reel not found"));
        return takeSnapshot(reel.getAccount(), reel, Instant.now());
    }

    @Transactional
    public int syncFollowerHours(Long accountId) {
        IgAccount acc = accounts.findById(accountId).orElseThrow(() -> new NotFoundException("Account not found"));
        if (acc.getAccessToken() == null)
            throw new IllegalStateException("Instagram token is unavailable — please reconnect your account.");
        int rows = 0;
        try {
            for (OnlineFollowersDay day : instagram.onlineFollowers(acc.getAccessToken(), acc.getIgUserId())) {
                for (Map.Entry<Integer, Long> e : day.countsByHour().entrySet()) {
                    IgFollowerHour row = followerHours
                            .findByAccountIdAndDayDateAndHourOfDay(acc.getId(), day.day(), e.getKey())
                            .orElseGet(IgFollowerHour::new);
                    row.setAccount(acc);
                    row.setDayDate(day.day());
                    row.setHourOfDay(e.getKey());
                    row.setOnlineCount(e.getValue());
                    followerHours.save(row);
                    rows++;
                }
            }
        } catch (InstagramApiException e) {
            log.info("online_followers unavailable for @{}: {}", acc.getUsername(), e.getMessage());
        }
        return rows;
    }

    // ── Section 2: ffprobe ────────────────────────────────────────────────

    private void probeDurationIfNeeded(IgReel reel, String mediaUrl) {
        if (!FfprobeService.sourceBetter(reel.getDurationSource(), "ffprobe")) return;
        if (mediaUrl == null || mediaUrl.isBlank()) return;
        ffprobe.probeDuration(mediaUrl).ifPresent(dur -> {
            reel.setDurationSec(dur);
            reel.setDurationSource("ffprobe");
            log.debug("ffprobe duration for reel {}: {} s", reel.getMediaId(), dur);
        });
    }

    // ── snapshot ──────────────────────────────────────────────────────────

    boolean isSnapshotDue(IgReel reel, Optional<IgReelSnapshot> last, Instant now) {
        if (last.isEmpty()) return true;
        double ageHours = hoursBetween(reel.getPostedAt(), now);
        double lastHours = last.get().getHoursSincePost();
        for (int cp : checkpoints) {
            if (ageHours >= cp && lastHours < cp) return true;
        }
        return false;
    }

    private IgReelSnapshot takeSnapshot(IgAccount acc, IgReel reel, Instant now) {
        Map<String, Double> m = instagram.reelInsights(acc.getAccessToken(), reel.getMediaId());
        IgReelSnapshot s = new IgReelSnapshot();
        s.setReel(reel);
        s.setTakenAt(now);
        s.setHoursSincePost(hoursBetween(reel.getPostedAt(), now));
        s.setViews(asLong(m.get("views")));
        s.setReach(asLong(m.get("reach")));
        s.setLikes(asLong(m.get("likes")));
        s.setComments(asLong(m.get("comments")));
        s.setShares(asLong(m.get("shares")));
        s.setSaved(asLong(m.get("saved")));
        s.setReposts(asLong(m.get("reposts")));
        s.setAvgWatchTimeMs(asLong(m.get("ig_reels_avg_watch_time")));
        Double skip = m.get("reels_skip_rate");
        s.setSkipRate(skip != null && skip > 0 && skip <= 1.0 ? skip * 100 : skip);

        // Section 3: follows + profile_visits
        Double follows = m.get("follows");
        Double profileVisits = m.get("profile_visits");
        if (follows == null) {
            follows = estimateFollows(acc, reel, s.getHoursSincePost());
            if (follows != null) s.setFollowsEstimated(true);
        }
        s.setFollows(asLong(follows));
        s.setProfileVisits(asLong(profileVisits));

        // Section 3: CTA comments
        if (reel.getCtaKeyword() != null && !reel.getCtaKeyword().isBlank()) {
            List<String> commentTexts = instagram.reelComments(acc.getAccessToken(), reel.getMediaId());
            long ctaCount = CtaCommentMatcher.countMatching(commentTexts, reel.getCtaKeyword());
            s.setCtaComments(ctaCount);
            if (s.getReach() != null && s.getReach() > 0) {
                s.setCtaRate(100.0 * ctaCount / s.getReach());
            }
            // Section 3: flag zero CTA replies at 24h
            if (s.getHoursSincePost() >= 20 && ctaCount == 0) {
                log.info("CTA '{}' got no replies on reel {} at {}h — placements: {}",
                        reel.getCtaKeyword(), reel.getMediaId(), (int) s.getHoursSincePost(), reel.getCtaPlacement());
            }
        }

        reel.setLastSnapshotAt(now);
        return snapshots.save(s);
    }

    /**
     * Section 3: fallback follows estimate — raw delta of account followers since posting.
     * Returns null when data is insufficient. Stored with followsEstimated = true.
     */
    private Double estimateFollows(IgAccount acc, IgReel reel, double ageHours) {
        if (ageHours < 20) return null; // too early
        if (reel.getFollowersAtPost() == null || acc.getFollowersCount() == null) return null;
        return (double) (acc.getFollowersCount() - reel.getFollowersAtPost());
    }

    // ── helpers ───────────────────────────────────────────────────────────

    static double hoursBetween(Instant from, Instant to) {
        return Duration.between(from, to).toMinutes() / 60.0;
    }

    private static Long asLong(Double d) {
        return d == null ? null : Math.round(d);
    }

    private static String truncate(String s) {
        return s == null ? null : (s.length() > 990 ? s.substring(0, 990) + "..." : s);
    }
}
