package com.creatorcoach.feedback.repo;

import com.creatorcoach.feedback.domain.CriticPrediction;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CriticPredictionRepository extends JpaRepository<CriticPrediction, Long> {
    List<CriticPrediction> findByReelId(Long reelId);
}
