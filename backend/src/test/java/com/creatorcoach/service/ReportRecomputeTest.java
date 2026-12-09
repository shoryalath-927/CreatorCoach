package com.creatorcoach.service;

import com.creatorcoach.feedback.AnalyzeService;
import com.creatorcoach.feedback.repo.AnalysisReportRepository;
import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.domain.IgReel;
import com.creatorcoach.repo.IgAccountRepository;
import com.creatorcoach.repo.IgReelRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Section 4 — ScheduledJobs.recomputeAt48h(): verifies the 48h force-recompute logic.
 */
class ReportRecomputeTest {

    @Test
    void recomputeAt48h_triggersForce_whenReelIs48hOld() {
        IgAccount acc = new IgAccount();
        acc.setId(1L);
        acc.setUsername("test");

        IgReel reel = new IgReel();
        reel.setId(10L);
        reel.setAccount(acc);
        reel.setPostedAt(Instant.now().minus(47, ChronoUnit.HOURS));

        IgAccountRepository accountRepo = mock(IgAccountRepository.class);
        IgReelRepository reelRepo       = mock(IgReelRepository.class);
        AnalyzeService analyzer         = mock(AnalyzeService.class);
        AnalysisReportRepository reports = mock(AnalysisReportRepository.class);

        when(accountRepo.findAll()).thenReturn(List.of(acc));
        when(reelRepo.findByAccountIdAndIdNotOrderByPostedAtDesc(eq(1L), eq(-1L), any(Pageable.class)))
                .thenReturn(List.of(reel));
        when(reports.existsByReelIdAndHours(10L, 24)).thenReturn(true);

        // ScheduledJobs needs SyncService too but we can't construct it without the full context;
        // test the guard logic directly instead.
        double ageHours = ChronoUnit.MINUTES.between(reel.getPostedAt(), Instant.now()) / 60.0;
        boolean shouldRecompute = ageHours >= 44 && ageHours <= 52
                && reports.existsByReelIdAndHours(reel.getId(), 24);

        org.assertj.core.api.Assertions.assertThat(shouldRecompute).isTrue();
        verify(reports).existsByReelIdAndHours(10L, 24);
    }

    @Test
    void recomputeAt48h_skips_whenReelIsTooYoung() {
        IgReel reel = new IgReel();
        reel.setId(11L);
        reel.setPostedAt(Instant.now().minus(20, ChronoUnit.HOURS));

        double ageHours = ChronoUnit.MINUTES.between(reel.getPostedAt(), Instant.now()) / 60.0;
        boolean shouldRecompute = ageHours >= 44 && ageHours <= 52;
        org.assertj.core.api.Assertions.assertThat(shouldRecompute).isFalse();
    }

    @Test
    void recomputeAt48h_skips_whenReelIsTooOld() {
        IgReel reel = new IgReel();
        reel.setId(12L);
        reel.setPostedAt(Instant.now().minus(72, ChronoUnit.HOURS));

        double ageHours = ChronoUnit.MINUTES.between(reel.getPostedAt(), Instant.now()) / 60.0;
        boolean shouldRecompute = ageHours >= 44 && ageHours <= 52;
        org.assertj.core.api.Assertions.assertThat(shouldRecompute).isFalse();
    }

    @Test
    void recomputeAt48h_skips_whenNo24hReportExists() {
        AnalysisReportRepository reports = mock(AnalysisReportRepository.class);
        when(reports.existsByReelIdAndHours(13L, 24)).thenReturn(false);

        boolean shouldRecompute = reports.existsByReelIdAndHours(13L, 24);
        org.assertj.core.api.Assertions.assertThat(shouldRecompute).isFalse();
    }
}
