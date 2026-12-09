package com.creatorcoach.web;

import com.creatorcoach.feedback.repo.AnalysisReportRepository;
import com.creatorcoach.feedback.repo.BriefRepository;
import com.creatorcoach.repo.AiReportRepository;
import com.creatorcoach.repo.IgAccountRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.creatorcoach.repo.IgReelSnapshotRepository;
import com.creatorcoach.service.NotFoundException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@RestController
@RequestMapping("/api/accounts/{id}/audit")
public class AuditController {

    public record AccountHealth(
            Instant connectedAt,
            Instant lastSyncedAt,
            Instant tokenExpiresAt,
            Long followersCount,
            int totalReels,
            int totalSnapshots,
            int totalAiReports,
            int totalBriefs,
            int totalAnalyses,
            String lastSyncError
    ) {}

    public record ActivityEvent(
            String type,         // REEL_SYNCED | SNAPSHOT | AI_REPORT | BRIEF | ANALYSIS | ACCOUNT_CONNECTED
            Instant at,
            String title,
            String detail
    ) {}

    public record AuditLog(
            AccountHealth health,
            List<ActivityEvent> recentActivity
    ) {}

    private final IgAccountRepository accounts;
    private final IgReelRepository reels;
    private final IgReelSnapshotRepository snapshots;
    private final AiReportRepository aiReports;
    private final BriefRepository briefs;
    private final AnalysisReportRepository analyses;

    public AuditController(IgAccountRepository accounts, IgReelRepository reels,
                           IgReelSnapshotRepository snapshots, AiReportRepository aiReports,
                           BriefRepository briefs, AnalysisReportRepository analyses) {
        this.accounts = accounts;
        this.reels = reels;
        this.snapshots = snapshots;
        this.aiReports = aiReports;
        this.briefs = briefs;
        this.analyses = analyses;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public AuditLog audit(@PathVariable Long id) {
        var account = accounts.findById(id)
                .orElseThrow(() -> new NotFoundException("Account not found"));

        var reelList = reels.findByAccountIdOrderByPostedAtDesc(id);

        // ── Category 1: health stats ──────────────────────────────────────
        int totalSnaps  = 0;
        int totalAiRep  = 0;
        int totalAnal   = 0;
        List<ActivityEvent> events = new ArrayList<>();

        // Account connected event
        events.add(new ActivityEvent("ACCOUNT_CONNECTED", account.getConnectedAt(),
                "Account connected", "@" + account.getUsername() + " connected to Creator Coach"));

        for (var reel : reelList) {
            // Reel synced
            events.add(new ActivityEvent("REEL_SYNCED", reel.getPostedAt(),
                    "Reel posted",
                    shorten(reel.getCaption(), 80)));

            // Snapshots
            var snaps = snapshots.findByReelIdOrderByTakenAtAsc(reel.getId());
            totalSnaps += snaps.size();
            if (!snaps.isEmpty()) {
                var last = snaps.get(snaps.size() - 1);
                events.add(new ActivityEvent("SNAPSHOT", last.getTakenAt(),
                        "Snapshot taken",
                        String.format("%.0fh after post — views: %s, reach: %s",
                                last.getHoursSincePost(),
                                last.getViews() != null ? fmt(last.getViews()) : "—",
                                last.getReach() != null ? fmt(last.getReach()) : "—")));
            }

            // AI reports
            aiReports.findTopByReelIdOrderByCreatedAtDesc(reel.getId()).ifPresent(r -> {
                events.add(new ActivityEvent("AI_REPORT", r.getCreatedAt(),
                        "AI report generated",
                        "Score " + r.getOverallScore() + "/100 — " + shorten(r.getSummary(), 60)));
            });

            // Analysis reports
            var analList = analyses.findByReelId(reel.getId());
            totalAnal += analList.size();
            analList.forEach(a -> events.add(new ActivityEvent("ANALYSIS", a.getCreatedAt(),
                    "Deep analysis run", "At " + a.getHours() + "h after post")));
        }

        // AI reports total
        totalAiRep = (int) events.stream().filter(e -> "AI_REPORT".equals(e.type())).count();

        // Briefs
        var briefList = briefs.findByAccountIdOrderByCreatedAtDesc(id);
        briefList.forEach(b -> events.add(new ActivityEvent("BRIEF", b.getCreatedAt(),
                "Brief generated",
                b.getTestingGene() != null ? "Testing gene: " + b.getTestingGene() : "Draft brief")));

        AccountHealth health = new AccountHealth(
                account.getConnectedAt(),
                account.getLastSyncedAt(),
                account.getTokenExpiresAt(),
                account.getFollowersCount(),
                reelList.size(),
                totalSnaps,
                totalAiRep,
                briefList.size(),
                totalAnal,
                account.getLastSyncError()
        );

        // ── Category 2: recent activity (last 30, newest first) ───────────
        List<ActivityEvent> recent = events.stream()
                .filter(e -> e.at() != null)
                .sorted(Comparator.comparing(ActivityEvent::at).reversed())
                .limit(30)
                .toList();

        return new AuditLog(health, recent);
    }

    private static String shorten(String s, int max) {
        if (s == null || s.isBlank()) return "(no caption)";
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private static String fmt(long n) {
        if (n >= 1_000_000) return String.format("%.1fM", n / 1_000_000.0);
        if (n >= 1_000)     return String.format("%.1fK", n / 1_000.0);
        return String.valueOf(n);
    }
}
