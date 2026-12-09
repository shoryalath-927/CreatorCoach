package com.creatorcoach.web;

import com.creatorcoach.domain.AiReport;
import com.creatorcoach.domain.IgReel;
import com.creatorcoach.repo.AiReportRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.creatorcoach.repo.IgReelSnapshotRepository;
import com.creatorcoach.service.BenchmarkService;
import com.creatorcoach.service.FfprobeService;
import com.creatorcoach.service.NotFoundException;
import com.creatorcoach.service.ReportService;
import com.creatorcoach.service.SyncService;
import com.creatorcoach.web.dto.Dtos.*;
import jakarta.validation.Valid;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/reels")
public class ReelController {

    private final IgReelRepository reels;
    private final IgReelSnapshotRepository snapshots;
    private final AiReportRepository reports;
    private final BenchmarkService benchmarks;
    private final ReportService reportService;
    private final SyncService sync;

    public ReelController(IgReelRepository reels, IgReelSnapshotRepository snapshots, AiReportRepository reports,
                          BenchmarkService benchmarks, ReportService reportService, SyncService sync) {
        this.reels = reels;
        this.snapshots = snapshots;
        this.reports = reports;
        this.benchmarks = benchmarks;
        this.reportService = reportService;
        this.sync = sync;
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public ReelDetailDto get(@PathVariable Long id) {
        IgReel r = find(id);
        var history = snapshots.findByReelIdOrderByTakenAtAsc(id);
        AiReport report = reports.findTopByReelIdOrderByCreatedAtDesc(id).orElse(null);
        return new ReelDetailDto(
                ReelSummaryDto.of(r, history.isEmpty() ? null : history.get(history.size() - 1),
                        report == null ? null : report.getOverallScore()),
                history.stream().map(SnapshotDto::of).toList(),
                benchmarks.benchmark(id).orElse(null),
                report == null ? null : toDto(report));
    }

    /**
     * Section 2: manual entry only allowed when no better source exists.
     * durationSource="manual" is the lowest-priority source.
     */
    @PatchMapping("/{id}")
    @Transactional
    public ReelSummaryDto update(@PathVariable Long id, @RequestBody UpdateReelRequest req) {
        IgReel r = find(id);
        if (req.durationSec() != null && FfprobeService.sourceBetter(r.getDurationSource(), "manual")) {
            // Higher source wins — ignore manual edit silently; frontend shows the source label
        } else if (req.durationSec() != null) {
            r.setDurationSec(req.durationSec());
            r.setDurationSource("manual");
        }
        return ReelSummaryDto.of(r, snapshots.findTopByReelIdOrderByTakenAtDesc(id).orElse(null), null);
    }

    @PostMapping("/{id}/snapshot")
    public SnapshotDto snapshotNow(@PathVariable Long id) {
        return SnapshotDto.of(sync.snapshotNow(id));
    }

    @PostMapping("/{id}/report")
    public ReportDto generateReport(@PathVariable Long id) {
        return toDto(reportService.generate(id));
    }

    private ReportDto toDto(AiReport r) {
        return new ReportDto(r.getId(), r.getOverallScore(), r.getSummary(),
                reportService.readPoints(r.getStrongPointsJson()), reportService.readPoints(r.getWeakPointsJson()),
                r.getNextAction(), r.getSource(), r.getModel(), r.getBasedOnHours(), r.getCreatedAt());
    }

    private IgReel find(Long id) {
        return reels.findById(id).orElseThrow(() -> new NotFoundException("Reel not found"));
    }
}
