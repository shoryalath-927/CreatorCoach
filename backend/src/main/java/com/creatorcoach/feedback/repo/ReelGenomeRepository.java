package com.creatorcoach.feedback.repo;

import com.creatorcoach.feedback.domain.ReelGenome;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ReelGenomeRepository extends JpaRepository<ReelGenome, Long> {
    Optional<ReelGenome> findByReelId(Long reelId);
}
