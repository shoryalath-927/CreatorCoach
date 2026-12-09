package com.creatorcoach.web;

import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.domain.IgReel;
import com.creatorcoach.repo.AiReportRepository;
import com.creatorcoach.repo.IgAccountRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.creatorcoach.repo.IgReelSnapshotRepository;
import com.creatorcoach.service.BestTimeService;
import com.creatorcoach.service.BestTimeService.BestTime;
import com.creatorcoach.service.NotFoundException;
import com.creatorcoach.service.SyncService;
import com.creatorcoach.web.dto.Dtos.*;
import jakarta.validation.Valid;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/accounts")
public class AccountController {

    private final IgAccountRepository accounts;
    private final IgReelRepository reels;
    private final IgReelSnapshotRepository snapshots;
    private final AiReportRepository reports;
    private final SyncService sync;
    private final BestTimeService bestTime;

    public AccountController(IgAccountRepository accounts, IgReelRepository reels, IgReelSnapshotRepository snapshots,
                             AiReportRepository reports, SyncService sync, BestTimeService bestTime) {
        this.accounts = accounts;
        this.reels = reels;
        this.snapshots = snapshots;
        this.reports = reports;
        this.sync = sync;
        this.bestTime = bestTime;
    }

    @GetMapping
    public List<AccountDto> list() {
        return accounts.findAll().stream().map(AccountDto::of).toList();
    }

    @GetMapping("/{id}")
    public AccountDto get(@PathVariable Long id) {
        return AccountDto.of(find(id));
    }

    @PatchMapping("/{id}")
    @Transactional
    public AccountDto update(@PathVariable Long id, @Valid @RequestBody UpdateAccountRequest req) {
        IgAccount acc = find(id);
        acc.setCategory(req.category());
        return AccountDto.of(acc);
    }

    /** Manual "Sync now": reels + due snapshots + follower hours. */
    @PostMapping("/{id}/sync")
    public SyncResponse syncNow(@PathVariable Long id) {
        SyncService.SyncResult r = sync.syncAccount(id);
        int rows = sync.syncFollowerHours(id);
        return new SyncResponse(r.reelsSeen(), r.newReels(), r.snapshotsTaken(), rows, r.error());
    }

    @GetMapping("/{id}/reels")
    @Transactional(readOnly = true)
    public List<ReelSummaryDto> reels(@PathVariable Long id) {
        find(id);
        return reels.findByAccountIdOrderByPostedAtDesc(id).stream()
                .map(this::summary)
                .toList();
    }

    @GetMapping("/{id}/best-time")
    public BestTime bestTime(@PathVariable Long id) {
        find(id);
        return bestTime.compute(id);
    }

    /**
     * Search this account's synced reels by caption keyword.
     * Returns up to `limit` results sorted by reach (or views) at ~24h, highest first.
     */
    @GetMapping("/{id}/reels/search")
    @Transactional(readOnly = true)
    public List<ReelSearchResult> searchReels(
            @PathVariable Long id,
            @RequestParam String keyword,
            @RequestParam(defaultValue = "10") int limit) {
        find(id);
        return reels.searchByKeyword(id, keyword.trim()).stream()
                .map(r -> {
                    // best snapshot near 24 h
                    var snap = snapshots.findByReelIdOrderByTakenAtAsc(r.getId()).stream()
                            .filter(s -> s.getHoursSincePost() >= 6)
                            .max(java.util.Comparator.comparingDouble(s -> {
                                // prefer the snapshot closest to 24h but not less than 6h
                                long v = s.getReach() != null ? s.getReach() : (s.getViews() != null ? s.getViews() : 0);
                                return (double) v;
                            }))
                            .orElse(null);
                    Integer score = reports.findTopByReelIdOrderByCreatedAtDesc(r.getId())
                            .map(x -> x.getOverallScore()).orElse(null);
                    long reach = snap != null && snap.getReach() != null ? snap.getReach()
                            : snap != null && snap.getViews() != null ? snap.getViews() : 0;
                    long views = snap != null && snap.getViews() != null ? snap.getViews() : 0;
                    return new ReelSearchResult(r.getId(), r.getCaption(), r.getPermalink(),
                            r.getThumbnailUrl(), r.getPostedAt(), views, reach,
                            snap != null ? snap.getLikes() : null,
                            snap != null ? snap.getShares() : null,
                            snap != null ? snap.getSaved() : null,
                            snap != null ? snap.getSkipRate() : null,
                            score);
                })
                .sorted(java.util.Comparator.comparingLong(ReelSearchResult::reach).reversed())
                .limit(limit)
                .toList();
    }

    public record ReelSearchResult(
            Long id, String caption, String permalink, String thumbnailUrl,
            java.time.Instant postedAt,
            long views, long reach,
            Long likes, Long shares, Long saved,
            Double skipRate, Integer reportScore) {}

    private ReelSummaryDto summary(IgReel r) {
        return ReelSummaryDto.of(r,
                snapshots.findTopByReelIdOrderByTakenAtDesc(r.getId()).orElse(null),
                reports.findTopByReelIdOrderByCreatedAtDesc(r.getId()).map(x -> x.getOverallScore()).orElse(null));
    }

    private IgAccount find(Long id) {
        return accounts.findById(id).orElseThrow(() -> new NotFoundException("Account not found"));
    }
}
