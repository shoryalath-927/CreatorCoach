package com.creatorcoach.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "ig_reel", indexes = @Index(name = "idx_reel_account_posted", columnList = "account_id, posted_at"))
@Getter
@Setter
@NoArgsConstructor
public class IgReel {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id")
    private IgAccount account;

    @Column(name = "media_id", nullable = false, unique = true, length = 64)
    private String mediaId;

    @Column(columnDefinition = "TEXT")
    private String caption;

    @Column(name = "posted_at", nullable = false)
    private Instant postedAt;

    @Column(length = 500)
    private String permalink;

    @Column(name = "thumbnail_url", length = 2000)
    private String thumbnailUrl;

    /** Section 2: now Double to hold ffprobe precision (e.g. 41.2 s). */
    @Column(name = "duration_sec")
    private Double durationSec;

    /** Section 2: manual | manifest | ffprobe.  Higher source wins on write. */
    @Column(name = "duration_source", length = 20)
    private String durationSource = "manual";

    /** Section 2: last known video URL — used by ffprobe backfill; refreshed each sync. */
    @Column(name = "media_url", length = 2000)
    private String mediaUrl;

    /** Section 1: account follower count at the time the reel was first synced. */
    @Column(name = "followers_at_post")
    private Long followersAtPost;

    // ── Section 1: manifest-sourced fields ───────────────────────────────

    @Column(name = "cta_keyword", length = 100)
    private String ctaKeyword;

    /** JSON array: caption | voice | end_card */
    @Column(name = "cta_placement", length = 300)
    private String ctaPlacement;

    /** hook | cheat_sheet | mid | end */
    @Column(name = "cover_kind", length = 30)
    private String coverKind;

    @Column(name = "series_name", length = 200)
    private String seriesName;

    @Column(name = "series_part")
    private Integer seriesPart;

    @Column(name = "series_next", length = 200)
    private String seriesNext;

    @Column(name = "last_snapshot_at")
    private Instant lastSnapshotAt;
}
