package com.creatorcoach.feedback.repo;

import com.creatorcoach.feedback.domain.AnalysisReport;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AnalysisReportRepository extends JpaRepository<AnalysisReport, Long> {
    List<AnalysisReport> findByReelId(Long reelId);
    Optional<AnalysisReport> findByReelIdAndHours(Long reelId, int hours);
    boolean existsByReelIdAndHours(Long reelId, int hours);
}
