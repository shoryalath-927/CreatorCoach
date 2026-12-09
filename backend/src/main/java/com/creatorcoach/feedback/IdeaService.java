package com.creatorcoach.feedback;

import com.creatorcoach.feedback.repo.AnalysisReportRepository;
import com.creatorcoach.feedback.repo.ReelGenomeRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Generates reel ideas grounded in the creator's own history:
 *  - What topics have they covered?
 *  - What performed best (highest 24h analysis score)?
 *  - What rules are confirmed on their account?
 *  - What gene is currently being tested?
 *
 * The LLM gets all of this as context and returns N concrete, topic-specific ideas.
 */
@Service
public class IdeaService {

    private static final Logger log = LoggerFactory.getLogger(IdeaService.class);

    public record Idea(
            String title,          // short hook-style title for the idea
            String topic,          // topic slug (e.g. "kubernetes", "git-rebase")
            String angle,          // the specific angle / sub-topic
            String hookType,       // suggested hook style
            String hookLine,       // one example hook line in Hinglish
            String why             // why this should perform well (data-grounded reason)
    ) {}

    private final IgReelRepository reels;
    private final ReelGenomeRepository genomes;
    private final AnalysisReportRepository analysisReports;
    private final ObjectProvider<ChatModel> chatModel;
    private final ObjectMapper json;

    public IdeaService(IgReelRepository reels, ReelGenomeRepository genomes,
                       AnalysisReportRepository analysisReports,
                       ObjectProvider<ChatModel> chatModel, ObjectMapper json) {
        this.reels = reels;
        this.genomes = genomes;
        this.analysisReports = analysisReports;
        this.chatModel = chatModel;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public List<Idea> generate(Long accountId, int count) {
        ChatModel model = chatModel.getIfAvailable();
        if (model == null) {
            log.info("No LLM — returning empty ideas. Set AI_CHAT_PROVIDER=openai.");
            return List.of();
        }

        String context = buildContext(accountId);
        String prompt = buildPrompt(context, count);

        try {
            String raw = ChatClient.create(model).prompt().user(prompt).call().content();
            return parseIdeas(raw, count);
        } catch (Exception e) {
            log.warn("Idea generation failed: {}", e.getMessage());
            return List.of();
        }
    }

    // ── context builder ───────────────────────────────────────────────────

    private String buildContext(Long accountId) {
        StringBuilder sb = new StringBuilder();

        // Past reels with scores
        var pastReels = reels.findByAccountIdAndIdNotOrderByPostedAtDesc(
                accountId, -1L, PageRequest.of(0, 10));

        sb.append("Past reels (most recent first):\n");
        for (var reel : pastReels) {
            var genome = genomes.findByReelId(reel.getId());
            var report = analysisReports.findByReelId(reel.getId()).stream()
                    .max(Comparator.comparingInt(com.creatorcoach.feedback.domain.AnalysisReport::getHours));

            int score = report.map(r -> {
                try { return json.readTree(r.getReportJson()).path("verdict").path("score").asInt(0); }
                catch (Exception e) { return 0; }
            }).orElse(0);

            String topic = genome.map(g -> g.getTopic()).orElse("unknown");
            String hook  = genome.map(g -> g.getHookType()).orElse("?");
            String caption = reel.getCaption() == null ? "(no caption)"
                    : reel.getCaption().substring(0, Math.min(80, reel.getCaption().length()));

            sb.append(String.format("- topic=%s hook=%s score=%d caption: %s%n",
                    topic, hook, score, caption));
        }

        // Top topics by score
        Map<String, Integer> topicScores = new LinkedHashMap<>();
        for (var reel : pastReels) {
            genomes.findByReelId(reel.getId()).ifPresent(g -> {
                if (g.getTopic() == null) return;
                analysisReports.findByReelId(reel.getId()).stream()
                        .max(Comparator.comparingInt(com.creatorcoach.feedback.domain.AnalysisReport::getHours))
                        .ifPresent(r -> {
                            try {
                                int s = json.readTree(r.getReportJson()).path("verdict").path("score").asInt(0);
                                topicScores.merge(g.getTopic(), s, Math::max);
                            } catch (Exception ignored) {}
                        });
            });
        }
        if (!topicScores.isEmpty()) {
            sb.append("Best performing topics: ")
              .append(topicScores.entrySet().stream()
                      .sorted(Map.Entry.<String,Integer>comparingByValue().reversed())
                      .map(e -> e.getKey() + "(" + e.getValue() + "pts)")
                      .collect(Collectors.joining(", ")))
              .append("\n");
        }

        return sb.toString();
    }

    // ── prompt ─────────────────────────────────────────────────────────────

    private String buildPrompt(String context, int count) {
        return """
                You are a Hinglish Instagram Reels strategist for a tech education creator (audience: Indian devs/students).

                CREATOR HISTORY:
                %s

                TASK: Generate exactly %d fresh reel ideas. Each idea must:
                1. NOT repeat a topic already covered (from the history above).
                2. Build on what worked (high-score topics get related follow-ups, not repeats).
                3. Be specific enough to execute immediately (not "explain Docker" but "Docker volumes: 3 mistakes that corrupt your data").
                4. Suit a 30–60 second Hinglish Reel for Indian tech creators.

                Return ONLY a valid JSON array. Each element must have exactly these fields:
                {
                  "title": "short punchy title in English",
                  "topic": "topic slug, e.g. docker-volumes",
                  "angle": "specific angle / sub-topic in one sentence",
                  "hookType": "conflict_first | result_first | bold_claim | question_setup | myth_bust",
                  "hookLine": "one example hook line in Hinglish, under 15 words",
                  "why": "one sentence grounded in the creator's data above"
                }

                Return only the JSON array, no explanation, no markdown fences.
                """.formatted(context, count);
    }

    // ── parser ─────────────────────────────────────────────────────────────

    private List<Idea> parseIdeas(String raw, int count) {
        try {
            int start = raw.indexOf('['), end = raw.lastIndexOf(']');
            if (start < 0 || end <= start) {
                log.warn("No JSON array in ideas response: {}", raw.substring(0, Math.min(300, raw.length())));
                return List.of();
            }
            JsonNode arr = json.readTree(raw.substring(start, end + 1));
            List<Idea> out = new ArrayList<>();
            for (JsonNode n : arr) {
                out.add(new Idea(
                        n.path("title").asText(""),
                        n.path("topic").asText(""),
                        n.path("angle").asText(""),
                        n.path("hookType").asText("question_setup"),
                        n.path("hookLine").asText(""),
                        n.path("why").asText("")));
                if (out.size() >= count) break;
            }
            return out;
        } catch (Exception e) {
            log.warn("Failed to parse ideas JSON: {}", e.getMessage());
            return List.of();
        }
    }
}
