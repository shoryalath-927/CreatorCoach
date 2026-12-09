package com.creatorcoach.service;

import com.creatorcoach.config.AppProperties;
import com.creatorcoach.domain.IgReel;
import com.creatorcoach.domain.IgReelSnapshot;
import com.creatorcoach.repo.IgReelRepository;
import com.creatorcoach.repo.IgReelSnapshotRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.function.Function;

/**
 * Compares a reel with the creator's own recent reels at a similar age (a 2-day-old reel is compared
 * with other reels' 2-day numbers), then turns the comparison into plain strong/weak signals.
 */
@Service
public class BenchmarkService {

    public enum Verdict { STRONG, WEAK, NEUTRAL }

    /** Derived metrics for one snapshot. Rates are percentages. Any field may be null. */
    public record MetricSet(Long views, Long reach, Double engagementRate, Double shareRate, Double saveRate,
                            Double skipRate, Double avgWatchSec, Double completionRate) {}

    public record Signal(String metric, String label, Double value, Double median, Double ratio,
                         Verdict verdict, String explanation) {}

    public record Benchmark(double ageHours, MetricSet reel, MetricSet peerMedian, int peerCount, List<Signal> signals) {}

    /** Metrics where a lower number is better. */
    private static final Set<String> LOWER_IS_BETTER = Set.of("skipRate");

    private final IgReelRepository reels;
    private final IgReelSnapshotRepository snapshots;
    private final int peerCount;

    public BenchmarkService(IgReelRepository reels, IgReelSnapshotRepository snapshots, AppProperties props) {
        this.reels = reels;
        this.snapshots = snapshots;
        this.peerCount = props.sync().benchmarkPeerCount();
    }

    @Transactional(readOnly = true)
    public Optional<Benchmark> benchmark(Long reelId) {
        IgReel reel = reels.findById(reelId).orElseThrow(() -> new NotFoundException("Reel not found"));
        Optional<IgReelSnapshot> latest = snapshots.findTopByReelIdOrderByTakenAtDesc(reelId);
        if (latest.isEmpty()) return Optional.empty();

        double age = latest.get().getHoursSincePost();
        MetricSet mine = derive(latest.get(), reel.getDurationSec());

        List<MetricSet> peers = new ArrayList<>();
        for (IgReel peer : reels.findByAccountIdAndIdNotOrderByPostedAtDesc(
                reel.getAccount().getId(), reelId, PageRequest.of(0, peerCount))) {
            closestByAge(snapshots.findByReelIdOrderByTakenAtAsc(peer.getId()), age)
                    .ifPresent(s -> peers.add(derive(s, peer.getDurationSec())));
        }

        MetricSet median = new MetricSet(
                medianLong(peers, MetricSet::views),
                medianLong(peers, MetricSet::reach),
                median(peers, MetricSet::engagementRate),
                median(peers, MetricSet::shareRate),
                median(peers, MetricSet::saveRate),
                median(peers, MetricSet::skipRate),
                median(peers, MetricSet::avgWatchSec),
                median(peers, MetricSet::completionRate));

        return Optional.of(new Benchmark(age, mine, median, peers.size(), signals(mine, median, peers.size())));
    }

    public static MetricSet derive(IgReelSnapshot s, Double durationSec) {
        Long reach = s.getReach();
        Long interactions = sumNullable(s.getLikes(), s.getComments(), s.getShares(), s.getSaved());
        Double avgWatchSec = s.getAvgWatchTimeMs() == null ? null : s.getAvgWatchTimeMs() / 1000.0;
        Double completion = (avgWatchSec != null && durationSec != null && durationSec > 0)
                ? Math.min(100.0, 100.0 * avgWatchSec / durationSec) : null;
        return new MetricSet(
                s.getViews(), reach,
                pct(interactions, reach),
                pct(s.getShares(), reach),
                pct(s.getSaved(), reach),
                s.getSkipRate(),
                avgWatchSec,
                completion);
    }

    private List<Signal> signals(MetricSet me, MetricSet med, int peers) {
        List<Signal> out = new ArrayList<>();
        compare(out, "views", "Views", toD(me.views()), toD(med.views()), peers,
                "Reach the algorithm gave this reel compared with your usual reels at the same age.");
        compare(out, "shareRate", "Share rate", me.shareRate(), med.shareRate(), peers,
                "Shares per 100 people reached. Shares are one of the strongest signals for more reach.");
        compare(out, "saveRate", "Save rate", me.saveRate(), med.saveRate(), peers,
                "Saves per 100 people reached. People save content they find useful or want to rewatch.");
        compare(out, "engagementRate", "Engagement rate", me.engagementRate(), med.engagementRate(), peers,
                "Likes, comments, shares and saves per 100 people reached.");
        compare(out, "avgWatchSec", "Average watch time", me.avgWatchSec(), med.avgWatchSec(), peers,
                "How long people kept watching on average.");

        // Hook: absolute thresholds work even before there are peers to compare with.
        if (me.skipRate() != null) {
            Verdict v = me.skipRate() <= 30 ? Verdict.STRONG : me.skipRate() >= 50 ? Verdict.WEAK : Verdict.NEUTRAL;
            Double ratio = med.skipRate() != null && med.skipRate() > 0 ? me.skipRate() / med.skipRate() : null;
            if (v == Verdict.NEUTRAL && ratio != null && peers >= 3) v = verdictFor("skipRate", ratio);
            out.add(new Signal("skipRate", "Hook (3-second skip rate)", me.skipRate(), med.skipRate(), ratio, v,
                    "Share of viewers who left in the first 3 seconds. Lower is better; it shows how strong the opening is."));
        }
        if (me.completionRate() != null) {
            Verdict v = me.completionRate() >= 60 ? Verdict.STRONG : me.completionRate() < 30 ? Verdict.WEAK : Verdict.NEUTRAL;
            out.add(new Signal("completionRate", "Watch completion", me.completionRate(), med.completionRate(),
                    null, v, "Average watch time as a share of the reel length."));
        }
        return out;
    }

    private void compare(List<Signal> out, String key, String label, Double mine, Double med, int peers, String expl) {
        if (mine == null) return;
        if (med == null || med == 0 || peers < 3) {
            out.add(new Signal(key, label, mine, med, null, Verdict.NEUTRAL,
                    expl + " (Not enough past reels yet to compare.)"));
            return;
        }
        double ratio = mine / med;
        out.add(new Signal(key, label, mine, med, ratio, verdictFor(key, ratio), expl));
    }

    private static Verdict verdictFor(String key, double ratio) {
        boolean lowerBetter = LOWER_IS_BETTER.contains(key);
        double good = lowerBetter ? 1 / ratio : ratio;
        if (good >= 1.3) return Verdict.STRONG;
        if (good <= 0.7) return Verdict.WEAK;
        return Verdict.NEUTRAL;
    }

    static Optional<IgReelSnapshot> closestByAge(List<IgReelSnapshot> list, double age) {
        return list.stream().min(Comparator.comparingDouble(s -> Math.abs(s.getHoursSincePost() - age)));
    }

    private static Double median(List<MetricSet> list, Function<MetricSet, Double> f) {
        double[] vals = list.stream().map(f).filter(Objects::nonNull).mapToDouble(Double::doubleValue).sorted().toArray();
        if (vals.length == 0) return null;
        int mid = vals.length / 2;
        return vals.length % 2 == 1 ? vals[mid] : (vals[mid - 1] + vals[mid]) / 2.0;
    }

    private static Long medianLong(List<MetricSet> list, Function<MetricSet, Long> f) {
        Double m = median(list, x -> toD(f.apply(x)));
        return m == null ? null : Math.round(m);
    }

    private static Double toD(Long l) {
        return l == null ? null : l.doubleValue();
    }

    private static Double pct(Long part, Long whole) {
        if (part == null || whole == null || whole == 0) return null;
        return 100.0 * part / whole;
    }

    private static Long sumNullable(Long... parts) {
        long sum = 0;
        boolean any = false;
        for (Long p : parts) {
            if (p != null) { sum += p; any = true; }
        }
        return any ? sum : null;
    }
}
