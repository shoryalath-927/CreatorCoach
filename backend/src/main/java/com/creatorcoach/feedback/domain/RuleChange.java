package com.creatorcoach.feedback.domain;

import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.domain.IgReel;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** Audit row for every status change to a RuleState. Requires human approval in Stage 1. */
@Entity
@Table(name = "rule_change")
@Getter @Setter @NoArgsConstructor
public class RuleChange {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id")
    private IgAccount account;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rule_id")
    private FeedbackRule rule;

    @Column(name = "from_status", length = 20)
    private String fromStatus;

    @Column(name = "to_status", nullable = false, length = 20)
    private String toStatus;

    @Column(name = "from_confidence")
    private Double fromConfidence;

    @Column(name = "to_confidence", nullable = false)
    private double toConfidence;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String reason;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reel_id")
    private IgReel reel;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    /** null = pending approval; set to username when approved or "REJECTED" when rejected. */
    @Column(name = "approved_by", length = 100)
    private String approvedBy;
}
