package com.creatorcoach.instagram;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

/** Plain data returned by {@link InstagramClient}. */
public final class InstagramModels {

    private InstagramModels() {}

    public record ShortLivedToken(String accessToken, String userId) {}

    public record LongLivedToken(String accessToken, long expiresInSeconds) {}

    public record Profile(String userId, String username, String accountType, Long followersCount, Long mediaCount) {}

    /** Section 2: mediaUrl added for ffprobe duration probing. */
    public record Media(String id, String mediaProductType, String caption, Instant timestamp,
                        String permalink, String thumbnailUrl, String mediaUrl) {}

    /** One day of online_followers: hour (0-23) -> count. */
    public record OnlineFollowersDay(LocalDate day, Map<Integer, Long> countsByHour) {}

    /** A reel/post from a hashtag top_media search (another creator's public post — no metrics available). */
    public record InspirationReel(String id, String caption, String permalink,
                                  String thumbnailUrl, Instant timestamp, String hashtag) {}

    public static class InstagramApiException extends RuntimeException {
        private final int status;

        public InstagramApiException(String message, int status) {
            super(message);
            this.status = status;
        }

        public int getStatus() {
            return status;
        }
    }
}
