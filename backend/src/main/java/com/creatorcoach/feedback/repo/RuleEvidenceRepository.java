package com.creatorcoach.feedback.repo;

import com.creatorcoach.feedback.domain.RuleEvidence;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RuleEvidenceRepository extends JpaRepository<RuleEvidence, Long> {
    List<RuleEvidence> findByRuleId(String ruleId);
    boolean existsByRuleIdAndReelId(String ruleId, Long reelId);
}
