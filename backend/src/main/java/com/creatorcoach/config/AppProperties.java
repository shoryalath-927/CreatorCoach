package com.creatorcoach.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * All app settings live under the "app" prefix in application.yml.
 */
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        String frontendUrl,
        String displayZone,
        Instagram instagram,
        Security security,
        Sync sync,
        Feedback feedback
) {

    public record Instagram(
            String clientId,
            String clientSecret,
            /** Must exactly match a redirect URI registered in the Meta app, e.g. http://localhost:8080/api/auth/instagram/callback */
            String redirectUri,
            /** Graph API version path segment, e.g. v23.0 */
            String graphVersion,
            /** Time zone the online_followers hour buckets are reported in. Verify against the Instagram app's Insights. */
            String onlineFollowersZone,
            /** How many pages of /me/media to read per sync (25 items per page). */
            int maxMediaPages,
            /**
             * Facebook Login for Business configuration id ("Unified login", required for newer Meta apps).
             * When set, login goes through facebook.com and data calls use graph.facebook.com.
             */
            String configId
    ) {}

    public record Security(
            /** Base64 encoded 32-byte AES key used to encrypt access tokens at rest. */
            String tokenEncryptionKey
    ) {}

    public record Sync(
            /** Hours after posting at which a snapshot is taken. */
            int[] checkpointsHours,
            /** How many of the creator's recent reels form the benchmark. */
            int benchmarkPeerCount
    ) {}

    public record Feedback(
            /**
             * 1 = manual loop (hypothesis mode, human picks next reel),
             * 2 = assisted loop (rule-based critic + one test gene per brief),
             * 3 = learning loop (Thompson sampling + regression critic + auto rules).
             * Auto-advances when reel count passes 10 (→2) and 25 (→3).
             */
            int stage
    ) {}
}
