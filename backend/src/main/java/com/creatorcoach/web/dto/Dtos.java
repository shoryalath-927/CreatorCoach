package com.creatorcoach.web.dto;

import com.creatorcoach.domain.*;
import com.creatorcoach.service.BenchmarkService.Benchmark;
import com.creatorcoach.service.ReportService.Point;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/** API request/response shapes. Entities never leave the service layer directly. */
public final class Dtos {

    private Dtos() {}

    public record AccountDto(Long id, String username, String accountType, Long followersCount, Long mediaCount,
                             String category, Instant tokenExpiresAt, Instant lastSyncedAt, String lastSyncError) {
        public static AccountDto of(IgAccount a) {
            return new AccountDto(a.getId(), a.getUsername(), a.getAccountType(), a.getFollowersCount(),
                    a.getMediaCount(), a.getCategory(), a.getTokenExpiresAt(), a.getLastSyncedAt(), a.getLastSyncError());
        }
    }

    public record SnapshotDto(Instant takenAt, double hoursSincePost, Long views, Long reach, Long likes,
                              Long comments, Long shares, Long saved, Long reposts, Long avgWatchTimeMs,
                              Double skipRate, Long follows, Long profileVisits, Boolean followsEstimated,
                              Long ctaComments, Double ctaRate) {
        public static SnapshotDto of(IgReelSnapshot s) {
            return s == null ? null : new SnapshotDto(s.getTakenAt(), s.getHoursSincePost(), s.getViews(),
                    s.getReach(), s.getLikes(), s.getComments(), s.getShares(), s.getSaved(), s.getReposts(),
                    s.getAvgWatchTimeMs(), s.getSkipRate(),
                    s.getFollows(), s.getProfileVisits(), s.isFollowsEstimated(),
                    s.getCtaComments(), s.getCtaRate());
        }
    }

    /** Section 2: durationSec is now Double; durationSource tells the UI whether to show read-only label. */
    public record ReelSummaryDto(Long id, Long accountId, String mediaId, String caption, Instant postedAt,
                                 String permalink, String thumbnailUrl, Double durationSec,
                                 String durationSource, SnapshotDto latest, Integer reportScore) {
        public static ReelSummaryDto of(IgReel r, IgReelSnapshot latest, Integer reportScore) {
            return new ReelSummaryDto(r.getId(), r.getAccount().getId(), r.getMediaId(), r.getCaption(),
                    r.getPostedAt(), r.getPermalink(), r.getThumbnailUrl(), r.getDurationSec(),
                    r.getDurationSource(), SnapshotDto.of(latest), reportScore);
        }
    }

    public record ReportDto(Long id, Integer overallScore, String summary, List<Point> strongPoints,
                            List<Point> weakPoints, String nextAction, String source, String model,
                            Double basedOnHours, Instant createdAt) {}

    public record ReelDetailDto(ReelSummaryDto reel, List<SnapshotDto> snapshots, Benchmark benchmark,
                                ReportDto report) {}

    public record SyncResponse(int reelsSeen, int newReels, int snapshotsTaken, int followerHourRows, String error) {}

    public record UpdateAccountRequest(@Size(max = 64) String category) {}

    /** Section 2: Double to allow manifest-precision values; frontend may send integers. */
    public record UpdateReelRequest(Double durationSec) {}

    public record ErrorResponse(String error) {}
}
