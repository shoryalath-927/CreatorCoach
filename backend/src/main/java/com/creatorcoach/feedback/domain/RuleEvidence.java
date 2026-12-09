package com.creatorcoach.feedback.domain;

import com.creatorcoach.domain.IgReel;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One evidence record per rule per reel, written after the 24h analysis. */
@Entity
@Table(name = "rule_evidence")
@Getter
@Setter
@NoArgsConstructor
public class RuleEvidence {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "rule_id")
    private FeedbackRule rule;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reel_id")
    private IgReel reel;

    /** check_expr evaluated to true (rule was violated by this reel). */
    @Column(nullable = false)
    private boolean fired;

    /** Reel followed the rule's prescription (genome satisfies the target gene value). */
    @Column(nullable = false)
    private boolean obeyed;

    @Column(name = "metric_before")
    private Double metricBefore;

    @Column(name = "metric_after")
    private Double metricAfter;

    /** +1 obeyed and beat benchmark | -1 obeyed and missed | 0 not applicable */
    @Column(nullable = false)
    private int outcome;
}
