package com.creatorcoach.service;

import com.creatorcoach.domain.AiReport;
import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.domain.IgReel;
import com.creatorcoach.domain.IgReelSnapshot;
import com.creatorcoach.repo.AiReportRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.creatorcoach.repo.IgReelSnapshotRepository;
import com.creatorcoach.service.BenchmarkService.Benchmark;
import com.creatorcoach.service.BenchmarkService.Signal;
import com.creatorcoach.service.BenchmarkService.Verdict;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Builds the strong/weak report for a reel. Numbers come from BenchmarkService (deterministic);
 * the LLM only explains them in plain language and suggests what to try next.
 * If no chat model is configured, a rules-only report is produced from the same signals.
 */
@Service
public class ReportService {

    private static final Logger log = LoggerFactory.getLogger(ReportService.class);

    public record Point(String title, String detail) {}

    /** Shape the LLM must return. */
    public record ReportDraft(int overallScore, String summary, List<Point> strongPoints,
                              List<Point> weakPoints, String nextAction) {}

    private static final String SYSTEM_PROMPT = """
            You are a short-video coach for Instagram Reels creators in India.
            You receive one reel's metrics, the creator's own median for reels of the same age, and pre-computed signals.
            Rules:
            - Use ONLY the numbers given. Never invent metrics or reasons that the data cannot support.
            - Explain in plain, friendly language a non-technical creator understands. Keep each point to 1-2 sentences.
            - Give at most 3 strong points and at most 3 weak points, most important first.
            - If a metric is missing, do not guess it; you may say it will be available later.
            - nextAction must be ONE concrete thing to try in the next reel (e.g. how to change the first 3 seconds).
            - overallScore is 0-100, where 50 means "typical for this creator".
            - Write in %s.
            """;

    private final IgReelRepository reels;
    private final IgReelSnapshotRepository snapshots;
    private final AiReportRepository reports;
    private final BenchmarkService benchmarks;
    private final ObjectProvider<ChatModel> chatModel;
    private final ObjectMapper json;
    private final String language;
    private final String modelName;

    public ReportService(IgReelRepository reels, IgReelSnapshotRepository snapshots, AiReportRepository reports,
                         BenchmarkService benchmarks, ObjectProvider<ChatModel> chatModel,
                         ObjectMapper json,
                         @Value("${app.ai.report-language:simple English}") String language,
                         @Value("${spring.ai.openai.chat.options.model:unknown}") String modelName) {
        this.reels = reels;
        this.snapshots = snapshots;
        this.reports = reports;
        this.benchmarks = benchmarks;
        this.chatModel = chatModel;
        this.json = json;
        this.language = language;
        this.modelName = modelName;
    }

    @Transactional
    public AiReport generate(Long reelId) {
        IgReel reel = reels.findById(reelId).orElseThrow(() -> new NotFoundException("Reel not found"));
        Benchmark b = benchmarks.benchmark(reelId)
                .orElseThrow(() -> new IllegalStateException("No metrics yet for this reel. Run a sync first."));

        ReportDraft draft = null;
        String source = "rules";
        ChatModel model = chatModel.getIfAvailable();
        if (model != null) {
            try {
                draft = ChatClient.create(model).prompt()
                        .system(SYSTEM_PROMPT.formatted(language))
                        .user(buildUserPrompt(reel, b))
                        .call()
                        .entity(ReportDraft.class);
                source = "ai";
            } catch (RuntimeException e) {
                log.warn("AI report failed for reel {}, falling back to rules: {}", reelId, e.getMessage());
            }
        }
        if (draft == null) draft = rulesReport(b);

        AiReport r = new AiReport();
        r.setReel(reel);
        r.setOverallScore(Math.max(0, Math.min(100, draft.overallScore())));
        r.setSummary(draft.summary());
        r.setStrongPointsJson(write(draft.strongPoints()));
        r.setWeakPointsJson(write(draft.weakPoints()));
        r.setNextAction(draft.nextAction());
        r.setSource(source);
        r.setModel("ai".equals(source) ? modelName : null);
        r.setBasedOnHours(b.ageHours());
        r.setCreatedAt(Instant.now());
        return reports.save(r);
    }

    public List<Point> readPoints(String jsonText) {
        if (jsonText == null) return List.of();
        try {
            return json.readValue(jsonText, new TypeReference<List<Point>>() {});
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    private String buildUserPrompt(IgReel reel, Benchmark b) {
        IgAccount acc = reel.getAccount();
        StringBuilder sb = new StringBuilder();
        sb.append("Creator: @").append(acc.getUsername())
          .append(", followers: ").append(acc.getFollowersCount())
          .append(", category: ").append(Objects.requireNonNullElse(acc.getCategory(), "not set")).append('\n');
        sb.append("Reel caption: ").append(Objects.requireNonNullElse(reel.getCaption(), "(none)")).append('\n');
        sb.append("Reel length (sec): ").append(Objects.requireNonNullElse(reel.getDurationSec(), "unknown")).append('\n');
        sb.append(String.format(Locale.ROOT, "Age of reel: %.1f hours%n", b.ageHours()));
        sb.append("Compared with the creator's ").append(b.peerCount()).append(" most recent other reels at a similar age.\n\n");

        sb.append("Signals (metric | this reel | creator median | ratio | verdict):\n");
        for (Signal s : b.signals()) {
            sb.append(String.format(Locale.ROOT, "- %s | %s | %s | %s | %s%n", s.label(), fmt(s.value()),
                    fmt(s.median()), s.ratio() == null ? "n/a" : String.format(Locale.ROOT, "%.2fx", s.ratio()),
                    s.verdict()));
        }

        sb.append("\nGrowth (hours since post -> views, reach, shares):\n");
        for (IgReelSnapshot s : snapshots.findByReelIdOrderByTakenAtAsc(reel.getId())) {
            sb.append(String.format(Locale.ROOT, "- %.1fh -> %s, %s, %s%n", s.getHoursSincePost(),
                    s.getViews(), s.getReach(), s.getShares()));
        }
        return sb.toString();
    }

    private ReportDraft rulesReport(Benchmark b) {
        List<Point> strong = new ArrayList<>();
        List<Point> weak = new ArrayList<>();
        for (Signal s : b.signals()) {
            String detail = s.explanation() + " This reel: " + fmt(s.value())
                    + (s.median() != null ? ", your usual: " + fmt(s.median()) : "") + ".";
            if (s.verdict() == Verdict.STRONG && strong.size() < 3) strong.add(new Point(s.label() + " is strong", detail));
            if (s.verdict() == Verdict.WEAK && weak.size() < 3) weak.add(new Point(s.label() + " is weak", detail));
        }
        int score = 50 + 12 * strong.size() - 12 * weak.size();
        String summary = b.peerCount() < 3
                ? "Early report: there are not many past reels to compare with yet, so this is based mainly on the hook and watch time."
                : "Compared with your last " + b.peerCount() + " reels at the same age, this reel has "
                  + strong.size() + " strong and " + weak.size() + " weak signals.";
        String next = weak.stream().anyMatch(p -> p.title().startsWith("Hook"))
                ? "Make the first 3 seconds stronger: open with the most surprising moment or a bold on-screen line, no slow intro."
                : weak.stream().anyMatch(p -> p.title().startsWith("Share"))
                ? "End with a reason to share, such as a relatable line or a 'send this to a friend who...' prompt."
                : "Repeat what worked here (same format and opening style) in the next reel and compare the results.";
        return new ReportDraft(score, summary, strong, weak, next);
    }

    private static String fmt(Double d) {
        if (d == null) return "n/a";
        return d >= 1000 ? String.format(Locale.ROOT, "%,.0f", d) : String.format(Locale.ROOT, "%.1f", d);
    }

    private String write(List<Point> points) {
        try {
            return json.writeValueAsString(points == null ? List.of() : points);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
