package com.creatorcoach.repo;

import com.creatorcoach.domain.AiReport;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface AiReportRepository extends JpaRepository<AiReport, Long> {

    Optional<AiReport> findTopByReelIdOrderByCreatedAtDesc(Long reelId);
}
