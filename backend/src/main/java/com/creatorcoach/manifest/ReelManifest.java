package com.creatorcoach.manifest;

import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.domain.IgReel;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Persisted copy of a {@code .reel.json} manifest file uploaded from the render studio.
 * Raw JSON blobs (genes, beats, criticPrediction) are stored as TEXT for forward compatibility.
 */
@Entity
@Table(name = "reel_manifest")
@Getter
@Setter
@NoArgsConstructor
public class ReelManifest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id")
    private IgAccount account;

    /** Null until the manifest is linked to an Instagram reel. */
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reel_id")
    private IgReel reel;

    @Column(name = "manifest_version")
    private int manifestVersion = 1;

    @Column(name = "account_handle", length = 100)
    private String accountHandle;

    @Column(length = 500)
    private String title;

    @Column(length = 200)
    private String topic;

    @Column(name = "series_name", length = 200)
    private String seriesName;

    @Column(name = "series_part")
    private Integer seriesPart;

    @Column(name = "series_next", length = 200)
    private String seriesNext;

    @Column(name = "duration_sec")
    private Double durationSec;

    private Integer fps;
    private Integer width;
    private Integer height;

    @Column(name = "cover_time_sec")
    private Double coverTimeSec;

    /** hook | cheat_sheet | mid | end */
    @Column(name = "cover_kind", length = 30)
    private String coverKind;

    @Column(name = "cta_keyword", length = 100)
    private String ctaKeyword;

    /** JSON array string: ["caption","voice","end_card"] */
    @Column(name = "cta_placement", length = 300)
    private String ctaPlacement;

    /** Full genes object as JSON. */
    @Column(name = "genes_json", columnDefinition = "TEXT")
    private String genesJson;

    /** Full beats array as JSON. */
    @Column(name = "beats_json", columnDefinition = "TEXT")
    private String beatsJson;

    /** Optional criticPrediction block as JSON. */
    @Column(name = "critic_prediction_json", columnDefinition = "TEXT")
    private String criticPredictionJson;

    @Column(name = "imported_at", nullable = false)
    private Instant importedAt;

    @Column(name = "linked_at")
    private Instant linkedAt;

    /** duration | caption | manual */
    @Column(name = "match_method", length = 20)
    private String matchMethod;
}
