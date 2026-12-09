package com.creatorcoach.feedback.domain;

import com.creatorcoach.domain.IgAccount;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** Per-account Beta posterior and status for one rule. */
@Entity
@Table(name = "rule_state")
@Getter @Setter @NoArgsConstructor
public class RuleState {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rule_id")
    private FeedbackRule rule;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id")
    private IgAccount account;

    /** Compliant Beta alpha (successes + prior). */
    private double alpha = 1.0;
    /** Compliant Beta beta (failures + prior). */
    private double beta  = 1.0;

    /** Non-compliant Beta alpha. */
    @Column(name = "alpha_n")
    private double alphaN = 1.0;
    /** Non-compliant Beta beta. */
    @Column(name = "beta_n")
    private double betaN  = 1.0;

    @Column(name = "n_compliant")
    private int nCompliant = 0;

    @Column(name = "n_non_compliant")
    private int nNonCompliant = 0;

    /** P(compliant success rate > non-compliant success rate) from Monte Carlo. */
    private double confidence = 0.5;

    /** HYPOTHESIS | SUGGEST | BLOCK | CONTESTED | RETIRED */
    @Column(nullable = false, length = 20)
    private String status = "HYPOTHESIS";

    /** Incremented on every update — used for optimistic locking. */
    private int version = 0;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
