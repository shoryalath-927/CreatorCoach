package com.creatorcoach.service;

import com.creatorcoach.config.AppProperties;
import com.creatorcoach.domain.IgFollowerHour;
import com.creatorcoach.domain.IgReel;
import com.creatorcoach.domain.IgReelSnapshot;
import com.creatorcoach.repo.IgFollowerHourRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.creatorcoach.repo.IgReelSnapshotRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

/**
 * Best posting time = when this creator's followers are online (70%) + which posting hours
 * gave this creator's past reels the most views after ~24h (30%). All hours shown in app.display-zone.
 */
@Service
public class BestTimeService {

    public record HourScore(int hour, Double avgOnlineFollowers, Double medianViews24h, int reelsPosted, double score) {}

    public record Window(int peakHour, String postAround, double score, String reason) {}

    public record BestTime(String zone, List<HourScore> hours, List<Window> topWindows,
                           int daysOfFollowerData, int reelsUsed, String note) {}

    private final IgFollowerHourRepository followerHours;
    private final IgReelRepository reels;
    private final IgReelSnapshotRepository snapshots;
    private final ZoneId sourceZone;
    private final ZoneId displayZone;

    public BestTimeService(IgFollowerHourRepository followerHours, IgReelRepository reels,
                           IgReelSnapshotRepository snapshots, AppProperties props) {
        this.followerHours = followerHours;
        this.reels = reels;
        this.snapshots = snapshots;
        this.sourceZone = ZoneId.of(props.instagram().onlineFollowersZone());
        this.displayZone = ZoneId.of(props.displayZone());
    }

    @Transactional(readOnly = true)
    public BestTime compute(Long accountId) {
        // 1) Followers online per display-zone hour, averaged over the last 30 days
        double[] onlineSum = new double[24];
        int[] onlineN = new int[24];
        Set<LocalDate> days = new HashSet<>();
        for (IgFollowerHour h : followerHours.findByAccountIdAndDayDateGreaterThanEqual(
                accountId, LocalDate.now(sourceZone).minusDays(30))) {
            int hour = h.getDayDate().atTime(h.getHourOfDay(), 0).atZone(sourceZone)
                    .withZoneSameInstant(displayZone).getHour();
            onlineSum[hour] += h.getOnlineCount();
            onlineN[hour]++;
            days.add(h.getDayDate());
        }

        // 2) Views at ~24h for past reels, grouped by the hour they were posted
        Map<Integer, List<Double>> viewsByHour = new HashMap<>();
        int reelsUsed = 0;
        for (IgReel r : reels.findByAccountIdOrderByPostedAtDesc(accountId)) {
            Optional<IgReelSnapshot> s = BenchmarkService.closestByAge(snapshots.findByReelIdOrderByTakenAtAsc(r.getId()), 24);
            if (s.isEmpty() || s.get().getViews() == null || s.get().getHoursSincePost() < 12) continue;
            int hour = r.getPostedAt().atZone(displayZone).getHour();
            viewsByHour.computeIfAbsent(hour, k -> new ArrayList<>()).add(s.get().getViews().doubleValue());
            reelsUsed++;
        }

        Double[] avgOnline = new Double[24];
        Double[] medViews = new Double[24];
        double maxOnline = 0, maxViews = 0;
        for (int h = 0; h < 24; h++) {
            avgOnline[h] = onlineN[h] == 0 ? null : onlineSum[h] / onlineN[h];
            List<Double> v = viewsByHour.get(h);
            medViews[h] = (v == null || v.size() < 2) ? null : median(v); // need 2+ reels in an hour to trust it
            if (avgOnline[h] != null) maxOnline = Math.max(maxOnline, avgOnline[h]);
            if (medViews[h] != null) maxViews = Math.max(maxViews, medViews[h]);
        }

        boolean hasOnline = maxOnline > 0, hasViews = maxViews > 0;
        List<HourScore> hours = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            double on = hasOnline && avgOnline[h] != null ? avgOnline[h] / maxOnline : 0;
            double pf = hasViews && medViews[h] != null ? medViews[h] / maxViews : 0;
            double score = hasOnline && hasViews ? 0.7 * on + 0.3 * pf : hasOnline ? on : pf;
            hours.add(new HourScore(h, avgOnline[h], medViews[h],
                    viewsByHour.getOrDefault(h, List.of()).size(), round(score * 100)));
        }

        List<Window> top = hours.stream()
                .filter(x -> x.score() > 0)
                .sorted(Comparator.comparingDouble(HourScore::score).reversed())
                .limit(3)
                .map(x -> new Window(x.hour(), String.format("%02d:30", (x.hour() + 23) % 24), x.score(), reason(x)))
                .toList();

        String note = !hasOnline && !hasViews
                ? "Not enough data yet. Follower-online data arrives after the daily job runs (accounts need enough followers), and posting-hour data needs at least 2 reels per hour."
                : "Post about 30 minutes before the peak hour so the reel is ready when followers come online.";

        return new BestTime(displayZone.getId(), hours, top, days.size(), reelsUsed, note);
    }

    private static String reason(HourScore x) {
        List<String> parts = new ArrayList<>();
        if (x.avgOnlineFollowers() != null) parts.add(String.format("~%,.0f followers online", x.avgOnlineFollowers()));
        if (x.medianViews24h() != null) parts.add(String.format("your reels posted then got ~%,.0f views in 24h", x.medianViews24h()));
        return String.join("; ", parts);
    }

    private static double median(List<Double> v) {
        List<Double> s = new ArrayList<>(v);
        Collections.sort(s);
        int m = s.size() / 2;
        return s.size() % 2 == 1 ? s.get(m) : (s.get(m - 1) + s.get(m)) / 2;
    }

    private static double round(double d) {
        return Math.round(d * 10) / 10.0;
    }
}
