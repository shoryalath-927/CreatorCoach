package com.creatorcoach.domain;

import com.creatorcoach.config.TokenCipher;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "ig_account")
@Getter
@Setter
@NoArgsConstructor
public class IgAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Instagram professional account id (from /me user_id). */
    @Column(name = "ig_user_id", nullable = false, unique = true, length = 64)
    private String igUserId;

    @Column(length = 100)
    private String username;

    @Column(name = "account_type", length = 32)
    private String accountType;

    @Column(name = "followers_count")
    private Long followersCount;

    @Column(name = "media_count")
    private Long mediaCount;

    /** Content category chosen by the creator (comedy, vlog, tech, ...). Used in AI prompts and future category benchmarks. */
    @Column(length = 64)
    private String category;

    @Convert(converter = TokenCipher.class)
    @Column(name = "access_token", nullable = false, length = 2048)
    private String accessToken;

    @Column(name = "token_expires_at")
    private Instant tokenExpiresAt;

    @Column(name = "token_refreshed_at")
    private Instant tokenRefreshedAt;

    @Column(name = "connected_at", nullable = false)
    private Instant connectedAt;

    @Column(name = "last_synced_at")
    private Instant lastSyncedAt;

    @Column(name = "last_sync_error", length = 1000)
    private String lastSyncError;
}
