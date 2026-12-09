package com.creatorcoach.feedback.domain;

import com.creatorcoach.domain.IgReel;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/** Next-reel brief produced by the generator. Awaits human approval before Reel Studio uses it. */
@Entity
@Table(name = "brief")
@Getter
@Setter
@NoArgsConstructor
public class Brief {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The best reel in the same topic family that this brief was derived from. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "base_reel_id")
    private IgReel baseReel;

    /** Full target genome as JSON (what the generator should aim for). */
    @Column(name = "genome_json", nullable = false, columnDefinition = "TEXT")
    private String genomeJson;

    /** JSON object showing only the genes that differ from the base reel. */
    @Column(name = "changed_json", columnDefinition = "TEXT")
    private String changedJson;

    /** Exactly one gene being explored via Thompson sampling. Null for fix-only briefs. */
    @Column(name = "testing_gene", length = 50)
    private String testingGene;

    /** JSON array of 3 hook line candidates written by the LLM. */
    @Column(name = "hook_options", columnDefinition = "TEXT")
    private String hookOptions;

    /** Topic this brief was generated for (from genome or override). */
    @Column(name = "topic", length = 100)
    private String topic;

    /** draft | approved | used */
    @Column(nullable = false, length = 20)
    private String status = "draft";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
