package com.creatorcoach.web;

import com.creatorcoach.repo.AiReportRepository;
import com.creatorcoach.repo.IgAccountRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.creatorcoach.repo.IgReelSnapshotRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

@RestController
@RequestMapping("/api/chat")
public class ChatController {

    record ChatTurn(String role, String content) {}
    record ChatRequest(String message, List<ChatTurn> history, Long accountId, Long reelId) {}
    record ChatResponse(String reply) {}

    private static final String GROQ_URL = "https://api.groq.com/openai/v1/chat/completions";

    private static final String SYSTEM_BASE = """
            You are an AI coach embedded inside Creator Coach, an Instagram Reels analytics platform.
            Help creators understand their performance, improve their content, and grow on Instagram.
            Be concise, friendly, and always give actionable advice specific to Reels.
            When you have metric data, refer to the actual numbers. If a metric is missing, say so.
            Keep responses under 150 words unless the question genuinely requires more detail.
            """;

    private final ObjectProvider<ChatModel> chatModel;
    private final IgAccountRepository accounts;
    private final IgReelRepository reels;
    private final IgReelSnapshotRepository snapshots;
    private final AiReportRepository reports;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newHttpClient();

    @Value("${GROQ_API_KEY:}") private String groqApiKey;
    @Value("${GROQ_MODEL:qwen/qwen3.8-27b}") private String groqModel;

    public ChatController(ObjectProvider<ChatModel> chatModel, IgAccountRepository accounts,
                          IgReelRepository reels, IgReelSnapshotRepository snapshots,
                          AiReportRepository reports, ObjectMapper json) {
        this.chatModel = chatModel;
        this.accounts = accounts;
        this.reels = reels;
        this.snapshots = snapshots;
        this.reports = reports;
        this.json = json;
    }

    @PostMapping
    @Transactional(readOnly = true)
    public ChatResponse chat(@RequestBody ChatRequest req) {
        String searchKeyword = extractSearchKeyword(req.message());
        String systemPrompt = SYSTEM_BASE + buildContext(req.accountId(), req.reelId(), searchKeyword);

        // 1. Try direct Groq call (just needs GROQ_API_KEY)
        if (!groqApiKey.isBlank()) {
            try {
                return new ChatResponse(callGroq(systemPrompt, req.history(), req.message()));
            } catch (Exception e) {
                return new ChatResponse("Groq error: " + e.getMessage());
            }
        }

        // 2. Fall back to Spring AI ChatModel (openai-compatible, any provider)
        ChatModel model = chatModel.getIfAvailable();
        if (model != null) {
            try {
                List<Message> messages = new ArrayList<>();
                messages.add(new SystemMessage(systemPrompt));
                if (req.history() != null) {
                    for (ChatTurn t : req.history()) {
                        if ("user".equals(t.role())) messages.add(new UserMessage(t.content()));
                        else if ("assistant".equals(t.role())) messages.add(new AssistantMessage(t.content()));
                    }
                }
                messages.add(new UserMessage(req.message()));
                String reply = model.call(new Prompt(messages)).getResult().getOutput().getText();
                return new ChatResponse(reply);
            } catch (RuntimeException e) {
                return new ChatResponse("Sorry, I couldn't reach the AI right now. Please try again.");
            }
        }

        return new ChatResponse("AI chat is not configured. Set GROQ_API_KEY to a free Groq key (console.groq.com) to enable it.");
    }

    private String callGroq(String systemPrompt, List<ChatTurn> history, String userMessage) throws Exception {
        ArrayNode messages = json.createArrayNode();

        ObjectNode sys = json.createObjectNode();
        sys.put("role", "system");
        sys.put("content", systemPrompt);
        messages.add(sys);

        if (history != null) {
            for (ChatTurn t : history) {
                ObjectNode m = json.createObjectNode();
                m.put("role", t.role());
                m.put("content", t.content());
                messages.add(m);
            }
        }

        ObjectNode user = json.createObjectNode();
        user.put("role", "user");
        user.put("content", userMessage);
        messages.add(user);

        ObjectNode body = json.createObjectNode();
        body.put("model", groqModel);
        body.set("messages", messages);
        body.put("max_tokens", 400);
        body.put("temperature", 0.7);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(GROQ_URL))
                .header("Authorization", "Bearer " + groqApiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();

        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200) {
            throw new RuntimeException("Groq returned HTTP " + response.statusCode() + ": " + response.body().substring(0, Math.min(200, response.body().length())));
        }

        JsonNode root = json.readTree(response.body());
        return root.path("choices").path(0).path("message").path("content").asText();
    }

    // ── reel keyword search for chat ──────────────────────────────────────

    /** Extracts a search keyword from the user message if it looks like a reel search query. */
    private String extractSearchKeyword(String message) {
        String lower = message.toLowerCase();
        // Patterns: "best X reels", "my X videos", "top X", "find X reels", "show X"
        java.util.regex.Pattern p = java.util.regex.Pattern.compile(
            "(?:best|top|most|my|show|find|search|about|related to|on)\\s+([a-z0-9._-]{3,30})(?:\\s+reels?|\\s+videos?)?",
            java.util.regex.Pattern.CASE_INSENSITIVE);
        java.util.regex.Matcher m = p.matcher(lower);
        if (m.find()) {
            String kw = m.group(1).trim();
            // Skip generic words
            if (!kw.matches("my|me|the|your|any|all|some|more|reel|video|post|content")) return kw;
        }
        return null;
    }

    private String buildReelSearchContext(Long accountId, String keyword) {
        if (accountId == null || keyword == null) return "";
        try {
            var found = reels.searchByKeyword(accountId, keyword);
            if (found.isEmpty()) return "\nNo reels found matching '" + keyword + "'.";

            StringBuilder ctx = new StringBuilder();
            ctx.append("\n--- Reels matching '").append(keyword).append("' (sorted by reach) ---\n");
            found.stream()
                .map(reel -> {
                    var snap = snapshots.findByReelIdOrderByTakenAtAsc(reel.getId()).stream()
                        .filter(s -> s.getHoursSincePost() >= 6 && s.getReach() != null)
                        .max(java.util.Comparator.comparingLong(s -> s.getReach()))
                        .orElse(null);
                    long reach = snap != null && snap.getReach() != null ? snap.getReach() : 0;
                    return new Object[]{ reel, snap, reach };
                })
                .sorted((a, b) -> Long.compare((long)b[2], (long)a[2]))
                .limit(5)
                .forEach(arr -> {
                    var reel = (com.creatorcoach.domain.IgReel) arr[0];
                    var snap = (com.creatorcoach.domain.IgReelSnapshot) arr[1];
                    long reach = (long) arr[2];
                    String caption = reel.getCaption() != null
                        ? reel.getCaption().substring(0, Math.min(120, reel.getCaption().length())) : "(no caption)";
                    ctx.append("• ").append(caption).append("\n");
                    ctx.append("  Link: ").append(reel.getPermalink() != null ? reel.getPermalink() : "not available").append("\n");
                    if (snap != null) {
                        if (snap.getViews() != null) ctx.append("  Views: ").append(snap.getViews()).append(", ");
                        if (reach > 0) ctx.append("Reach: ").append(reach).append(", ");
                        if (snap.getLikes() != null) ctx.append("Likes: ").append(snap.getLikes()).append(", ");
                        if (snap.getShares() != null) ctx.append("Shares: ").append(snap.getShares());
                        ctx.append("\n");
                        if (snap.getSkipRate() != null) ctx.append("  Skip rate: ").append(String.format(Locale.ROOT, "%.1f%%", snap.getSkipRate())).append("\n");
                    }
                    reports.findTopByReelIdOrderByCreatedAtDesc(reel.getId())
                        .ifPresent(r -> ctx.append("  AI score: ").append(r.getOverallScore()).append("/100 — ").append(r.getSummary() != null ? r.getSummary().substring(0, Math.min(80, r.getSummary().length())) : "").append("\n"));
                    ctx.append("\n");
                });
            return ctx.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private String buildContext(Long accountId, Long reelId) {
        return buildContext(accountId, reelId, null);
    }

    private String buildContext(Long accountId, Long reelId, String searchKeyword) {
        StringBuilder ctx = new StringBuilder();

        if (reelId != null) {
            reels.findById(reelId).ifPresent(reel -> {
                var account = reel.getAccount();
                ctx.append("\n--- Current context: Reel detail page ---\n");
                ctx.append("Creator: @").append(account.getUsername())
                   .append(", ").append(account.getFollowersCount()).append(" followers")
                   .append(", category: ").append(Objects.requireNonNullElse(account.getCategory(), "not set")).append('\n');
                ctx.append("Reel caption: ").append(Objects.requireNonNullElse(reel.getCaption(), "(none)")).append('\n');
                ctx.append("Duration: ").append(reel.getDurationSec() != null ? reel.getDurationSec() + "s" : "unknown").append('\n');
                ctx.append("Posted: ").append(reel.getPostedAt()).append('\n');

                snapshots.findTopByReelIdOrderByTakenAtDesc(reelId).ifPresent(s -> {
                    ctx.append(String.format(Locale.ROOT, "Latest metrics at %.1f hours after posting:\n", s.getHoursSincePost()));
                    if (s.getViews() != null)         ctx.append("  Views: ").append(s.getViews()).append('\n');
                    if (s.getReach() != null)         ctx.append("  Reach: ").append(s.getReach()).append('\n');
                    if (s.getLikes() != null)         ctx.append("  Likes: ").append(s.getLikes()).append('\n');
                    if (s.getComments() != null)      ctx.append("  Comments: ").append(s.getComments()).append('\n');
                    if (s.getShares() != null)        ctx.append("  Shares: ").append(s.getShares()).append('\n');
                    if (s.getSaved() != null)         ctx.append("  Saves: ").append(s.getSaved()).append('\n');
                    if (s.getSkipRate() != null)      ctx.append(String.format(Locale.ROOT, "  Skip rate: %.1f%%\n", s.getSkipRate()));
                    if (s.getAvgWatchTimeMs() != null) ctx.append(String.format(Locale.ROOT, "  Avg watch time: %.1fs\n", s.getAvgWatchTimeMs() / 1000.0));
                });

                reports.findTopByReelIdOrderByCreatedAtDesc(reelId).ifPresent(r -> {
                    ctx.append("AI report score: ").append(r.getOverallScore()).append("/100\n");
                    ctx.append("Summary: ").append(r.getSummary()).append('\n');
                    if (r.getNextAction() != null)
                        ctx.append("Suggested next action: ").append(r.getNextAction()).append('\n');
                });
            });
        } else if (accountId != null) {
            accounts.findById(accountId).ifPresent(acc -> {
                ctx.append("\n--- Current context: Account page ---\n");
                ctx.append("Creator: @").append(acc.getUsername()).append('\n');
                ctx.append("Followers: ").append(acc.getFollowersCount()).append('\n');
                ctx.append("Category: ").append(Objects.requireNonNullElse(acc.getCategory(), "not set")).append('\n');
                ctx.append("Last synced: ").append(acc.getLastSyncedAt()).append('\n');

                var reelList = reels.findByAccountIdOrderByPostedAtDesc(accountId);
                if (!reelList.isEmpty()) {
                    ctx.append("Recent reels (").append(reelList.size()).append(" total, showing last 5):\n");
                    reelList.stream().limit(5).forEach(r -> {
                        String caption = r.getCaption() != null
                                ? r.getCaption().substring(0, Math.min(80, r.getCaption().length()))
                                : "(no caption)";
                        ctx.append("  - ").append(caption).append(" [posted: ").append(r.getPostedAt()).append("]\n");
                    });
                }
            });
        }

        // Append reel search results if a topic keyword was detected
        if (searchKeyword != null) {
            ctx.append(buildReelSearchContext(accountId != null ? accountId
                    : (reelId != null ? reels.findById(reelId).map(r -> r.getAccount().getId()).orElse(null) : null),
                    searchKeyword));
        }

        if (ctx.isEmpty()) {
            ctx.append("\n--- No specific page context — answer general questions about Creator Coach, Instagram Reels, and content strategy. ---\n");
        }

        return ctx.toString();
    }
}
