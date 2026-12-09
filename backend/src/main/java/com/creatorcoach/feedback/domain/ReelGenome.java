package com.creatorcoach.feedback.domain;

import com.creatorcoach.domain.IgReel;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * The creative fingerprint of a reel.
 * Most genes are derived from the storyboard scenes; hookType and topic are tagged by the LLM.
 * Section 1 adds manifest-sourced genes (format, ending, postSlot, answerCardAtPct).
 * geneSources tracks each gene's last write origin: manifest | manual | derived.
 */
@Entity
@Table(name = "reel_genome")
@Getter
@Setter
@NoArgsConstructor
public class ReelGenome {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reel_id", unique = true)
    private IgReel reel;

    /** interview_question | conflict_first | bold_claim | result_first | myth_bust | incident | dialogue */
    @Column(name = "hook_type", length = 50)
    private String hookType;

    /** diagram_build | dialogue | voiceover_scenes | story */
    @Column(length = 30)
    private String format;

    /** empty | text_only | text+visual */
    @Column(name = "first_frame_density", length = 30)
    private String firstFrameDensity;

    @Column(name = "length_sec")
    private Double lengthSec;

    /** <=20s | 21-35s | 36-50s | 51-75s | >75s */
    @Column(name = "length_bucket", length = 20)
    private String lengthBucket;

    @Column(name = "setup_share")
    private Double setupShare;

    @Column(name = "payoff_position")
    private Double payoffPosition;

    @Column(name = "payoff_sec")
    private Double payoffSec;

    /** Answer card first appears at this percentage of total duration (e.g. 24 for 24%). */
    @Column(name = "answer_card_at_pct")
    private Integer answerCardAtPct;

    @Column(name = "concepts_per_reel")
    private Integer conceptsPerReel;

    /** none | everyday | desi_story */
    @Column(length = 30)
    private String analogy;

    /** none | tag_a_friend | send_to_someone */
    @Column(name = "share_trigger", length = 50)
    private String shareTrigger;

    @Column(name = "voice_pace_wps")
    private Double voicePaceWps;

    @Column(name = "max_hold_sec")
    private Double maxHoldSec;

    /** hook | mid | end */
    @Column(name = "cover_frame", length = 10)
    private String coverFrame;

    /** cheat_sheet | series | share_ask | cheat_sheet+series */
    @Column(length = 50)
    private String ending;

    /** morning | afternoon | evening | night — derived from reel.postedAt IST on link. */
    @Column(name = "post_slot", length = 20)
    private String postSlot;

    @Column(name = "post_hour_ist")
    private Integer postHourIst;

    @Column(length = 10)
    private String weekday;

    @Column(length = 100)
    private String topic;

    @Column(name = "has_concrete_visual")
    private Boolean hasConcreteVisual;

    @Column(name = "has_answer_card")
    private Boolean hasAnswerCard;

    /**
     * JSON object mapping gene name → source string (manifest | manual | derived).
     * A gene with source "manual" wins over manifest on re-link.
     */
    @Column(name = "gene_sources", columnDefinition = "TEXT")
    private String geneSources;
}
