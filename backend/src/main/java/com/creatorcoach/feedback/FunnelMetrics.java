package com.creatorcoach.feedback;

import com.creatorcoach.domain.IgReel;
import com.creatorcoach.domain.IgReelSnapshot;
import com.creatorcoach.service.BenchmarkService;

/**
 * Computed funnel metrics for one snapshot. All rates are fractions (0-1), not percentages.
 * Passed to the SpEL evaluation context as {@code metrics.*}.
 */
public record FunnelMetrics(
        Long views,
        Double passedThreeSec,   // 1 - skipRate/100; fraction who stayed past 3s
        Double skipRate,         // 0-100 as reported by Instagram
        Double avgWatchSec,
        Double completion,       // avgWatch / lengthSec; fraction 0-1
        Double stayerWatchSec,   // (avgWatch - skip*1.5) / (1 - skip/100); estimate
        Double saveRate,         // saves / reach as fraction
        Double shareRate,        // shares / reach as fraction
        Double viewsPerHour,     // first-2h velocity (null if not enough snapshots)
        double ageHours,
        String benchmarkTier     // cold_start_reference | own_median | rolling_20
) {

    public static FunnelMetrics of(IgReelSnapshot snap, IgReel reel, double ageHours, String tier,
                                   Double viewsPerHour) {
        BenchmarkService.MetricSet m = BenchmarkService.derive(snap, reel.getDurationSec());

        Double skipFrac = snap.getSkipRate() == null ? null : snap.getSkipRate() / 100.0;
        Double passed3s = skipFrac == null ? null : 1.0 - skipFrac;
        Double stayer = null;
        if (m.avgWatchSec() != null && skipFrac != null && skipFrac < 1.0) {
            stayer = (m.avgWatchSec() - skipFrac * 1.5) / (1.0 - skipFrac);
            stayer = Math.max(0, stayer);
        }
        Double saveR = m.saveRate() == null ? null : m.saveRate() / 100.0;
        Double shareR = m.shareRate() == null ? null : m.shareRate() / 100.0;
        Double comp = m.completionRate() == null ? null : m.completionRate() / 100.0;

        return new FunnelMetrics(snap.getViews(), passed3s, snap.getSkipRate(),
                m.avgWatchSec(), comp, stayer, saveR, shareR,
                viewsPerHour, ageHours, tier);
    }

    /** Convenience: status string for a metric vs its reference. lower=true for skip rate. */
    public static String status(Double value, Double ref, boolean lowerIsBetter) {
        if (value == null || ref == null || ref == 0) return "neutral";
        double ratio = lowerIsBetter ? ref / value : value / ref;
        if (ratio >= 1.1) return "good";
        if (ratio >= 0.8) return "warn";
        return "bad";
    }
}
