package com.creatorcoach.feedback.domain;

import com.creatorcoach.domain.IgReel;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** Pre-posting critic score stored when the reel is marked as posted. */
@Entity
@Table(name = "critic_prediction")
@Getter
@Setter
@NoArgsConstructor
public class CriticPrediction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reel_id")
    private IgReel reel;

    /** skip | completion | save_rate | share_rate | score */
    @Column(nullable = false, length = 20)
    private String stage;

    private Double predicted;

    @Column(name = "model_version", length = 50)
    private String modelVersion;
}
