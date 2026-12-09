package com.creatorcoach.feedback.repo;

import com.creatorcoach.feedback.domain.RuleChange;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RuleChangeRepository extends JpaRepository<RuleChange, Long> {
    List<RuleChange> findByAccountIdOrderByCreatedAtDesc(Long accountId);
    List<RuleChange> findByAccountIdAndApprovedByIsNullOrderByCreatedAtDesc(Long accountId);
}
