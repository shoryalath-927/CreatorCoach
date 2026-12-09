package com.creatorcoach.service;

import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.domain.IgReel;
import com.creatorcoach.feedback.AnalyzeService;
import com.creatorcoach.feedback.repo.AnalysisReportRepository;
import com.creatorcoach.repo.IgAccountRepository;
import com.creatorcoach.repo.IgReelRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Background jobs. Each account runs in its own transaction (via SyncService) so one failure
 * doesn't block the others. Insights webhooks aren't available with Instagram Login, so we poll.
 */
@Component
public class ScheduledJobs {

    private static final Logger log = LoggerFactory.getLogger(ScheduledJobs.class);

    private static final int[] CHECKPOINTS = {24, 72, 168};
    /** Section 4: recompute 24h report with fresh data when reel is ~48h old. */
    private static final int RECOMPUTE_AT_HOURS = 48;

    private final IgAccountRepository accounts;
    private final IgReelRepository reels;
    private final SyncService sync;
    private final AnalyzeService analyzer;
    private final AnalysisReportRepository analysisReports;

    public ScheduledJobs(IgAccountRepository accounts, IgReelRepository reels,
                         SyncService sync, AnalyzeService analyzer,
                         AnalysisReportRepository analysisReports) {
        this.accounts = accounts;
        this.reels = reels;
        this.sync = sync;
        this.analyzer = analyzer;
        this.analysisReports = analysisReports;
    }

    @Scheduled(cron = "${app.jobs.sync-cron}", zone = "${app.display-zone}")
    public void syncAllAccounts() {
        for (IgAccount acc : accounts.findAll()) {
            try {
                SyncService.SyncResult r = sync.syncAccount(acc.getId());
                log.info("Synced @{}: {} reels, {} new, {} snapshots{}", acc.getUsername(), r.reelsSeen(),
                        r.newReels(), r.snapshotsTaken(), r.error() == null ? "" : " (error: " + r.error() + ")");
            } catch (RuntimeException e) {
                log.error("Sync crashed for account {}", acc.getId(), e);
            }
        }
    }

    /** Every 15 min: for each reel past a checkpoint with no report yet, run analysis. */
    @Scheduled(cron = "0 */15 * * * *", zone = "${app.display-zone}")
    public void runAnalysis() {
        Instant now = Instant.now();
        for (IgAccount acc : accounts.findAll()) {
            for (IgReel reel : reels.findByAccountIdAndIdNotOrderByPostedAtDesc(
                    acc.getId(), -1L, org.springframework.data.domain.PageRequest.of(0, 100))) {
                if (reel.getPostedAt() == null) continue;
                double ageHours = ChronoUnit.MINUTES.between(reel.getPostedAt(), now) / 60.0;
                for (int cp : CHECKPOINTS) {
                    if (ageHours >= cp && ageHours <= cp + 30
                            && !analysisReports.existsByReelIdAndHours(reel.getId(), cp)) {
                        try {
                            analyzer.analyze(reel.getId(), cp);
                        } catch (RuntimeException e) {
                            log.info("Analysis skipped for reel {} at {}h: {}", reel.getId(), cp, e.getMessage());
                        }
                    }
                }
            }
        }
    }

    /**
     * Section 4: when a reel is ~48h old, force-recompute its 24h report so the score
     * reflects the fuller data picture. Window is 44–52h to tolerate cron timing jitter.
     */
    @Scheduled(cron = "0 */15 * * * *", zone = "${app.display-zone}")
    public void recomputeAt48h() {
        Instant now = Instant.now();
        for (IgAccount acc : accounts.findAll()) {
            for (IgReel reel : reels.findByAccountIdAndIdNotOrderByPostedAtDesc(
                    acc.getId(), -1L, org.springframework.data.domain.PageRequest.of(0, 100))) {
                if (reel.getPostedAt() == null) continue;
                double ageHours = ChronoUnit.MINUTES.between(reel.getPostedAt(), now) / 60.0;
                if (ageHours >= 44 && ageHours <= 52 && analysisReports.existsByReelIdAndHours(reel.getId(), 24)) {
                    try {
                        analyzer.analyze(reel.getId(), 24, true);
                    } catch (RuntimeException e) {
                        log.info("48h recompute skipped for reel {}: {}", reel.getId(), e.getMessage());
                    }
                }
            }
        }
    }

    @Scheduled(cron = "${app.jobs.follower-hours-cron}", zone = "${app.display-zone}")
    public void syncFollowerHours() {
        for (IgAccount acc : accounts.findAll()) {
            try {
                int rows = sync.syncFollowerHours(acc.getId());
                log.info("Stored {} follower-hour rows for @{}", rows, acc.getUsername());
            } catch (RuntimeException e) {
                log.error("Follower-hours job crashed for account {}", acc.getId(), e);
            }
        }
    }
}
