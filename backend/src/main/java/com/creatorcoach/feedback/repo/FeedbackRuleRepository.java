package com.creatorcoach.feedback.repo;

import com.creatorcoach.feedback.domain.FeedbackRule;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface FeedbackRuleRepository extends JpaRepository<FeedbackRule, String> {
    List<FeedbackRule> findByRuleTypeAndStatus(String ruleType, String status);
    List<FeedbackRule> findByStatus(String status);
}
