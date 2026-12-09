package com.creatorcoach.feedback.repo;

import com.creatorcoach.feedback.domain.RuleState;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface RuleStateRepository extends JpaRepository<RuleState, Long> {
    Optional<RuleState> findByRuleIdAndAccountId(String ruleId, Long accountId);
    List<RuleState> findByAccountIdOrderByRuleId(Long accountId);
}
