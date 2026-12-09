package com.creatorcoach.domain;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;

/**
 * How many followers were online in a given hour of a given day, as reported by online_followers.
 * Instagram only keeps 30 days of this, so we store it daily to build a longer history.
 * dayDate/hourOfDay are in app.instagram.online-followers-zone.
 */
@Entity
@Table(name = "ig_follower_hour",
        uniqueConstraints = @UniqueConstraint(name = "uq_follower_hour", columnNames = {"account_id", "day_date", "hour_of_day"}))
@Getter
@Setter
@NoArgsConstructor
public class IgFollowerHour {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id")
    private IgAccount account;

    @Column(name = "day_date", nullable = false)
    private LocalDate dayDate;

    @Column(name = "hour_of_day", nullable = false)
    private int hourOfDay;

    @Column(name = "online_count", nullable = false)
    private long onlineCount;
}
