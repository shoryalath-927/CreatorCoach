package com.creatorcoach.web;

import com.creatorcoach.instagram.InstagramClient;
import com.creatorcoach.instagram.InstagramModels.InspirationReel;
import com.creatorcoach.repo.IgAccountRepository;
import com.creatorcoach.service.NotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Searches Instagram's public hashtag top_media to find competitor/inspiration reels
 * for a given topic keyword.
 *
 * Flow: keyword → Groq generates relevant hashtags → Instagram hashtag search → top_media per tag →
 * deduplicate → rank by recency → return with caption + permalink.
 *
 * Note: Instagram does not expose view/reach counts for other creators' posts via the API.
 */
@RestController
@RequestMapping("/api/accounts/{id}/inspiration")
public class InspirationController {

    private static final Logger log = LoggerFactory.getLogger(InspirationController.class);
    private static final String GROQ_URL = "https://api.groq.com/openai/v1/chat/completions";

    public record InspirationResult(
            String keyword,
            List<String> hashtags,
            List<InspirationPost> reels,
            String note
    ) {}

    public record InspirationPost(
            String id,
            String caption,
            String captionSnippet,   // first 180 chars
            String permalink,
            String thumbnailUrl,
            Instant postedAt,
            String hashtag           // which hashtag surfaced this
    ) {}

    private final IgAccountRepository accounts;
    private final InstagramClient instagram;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newHttpClient();

    @Value("${GROQ_API_KEY:}") private String groqApiKey;
    @Value("${GROQ_MODEL:qwen/qwen3.8-27b}") private String groqModel;

    public InspirationController(IgAccountRepository accounts, InstagramClient instagram, ObjectMapper json) {
        this.accounts = accounts;
        this.instagram = instagram;
        this.json = json;
    }

    @GetMapping
    public InspirationResult inspire(
            @PathVariable Long id,
            @RequestParam String keyword,
            @RequestParam(defaultValue = "15") int limit) {

        var account = accounts.findById(id)
                .orElseThrow(() -> new NotFoundException("Account not found"));

        String token    = account.getAccessToken();
        String igUserId = account.getIgUserId();

        // 1. Generate relevant hashtags from keyword
        List<String> hashtags = generateHashtags(keyword);
        log.info("Inspiration search for '{}' using hashtags: {}", keyword, hashtags);

        // 2. For each hashtag: resolve ID → fetch top_media
        List<InspirationReel> collected = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();
        List<String> errors = new ArrayList<>();

        // Build keyword tokens for relevance filtering on broad hashtags
        Set<String> keywordTokens = Arrays.stream(keyword.toLowerCase().split("[^a-z0-9]+"))
                .filter(t -> t.length() > 2)
                .collect(Collectors.toSet());
        // First hashtag is the most specific (Groq puts it first, e.g. "loadbalancing" for "load balancing")
        String specificTag = hashtags.isEmpty() ? "" : hashtags.get(0);

        for (String tag : hashtags) {
            try {
                String hashtagId = instagram.hashtagId(token, igUserId, tag);
                if (hashtagId == null) {
                    log.debug("No hashtag ID found for #{}", tag);
                    continue;
                }
                List<InspirationReel> reels = instagram.topHashtagReels(token, igUserId, hashtagId, tag);
                for (InspirationReel r : reels) {
                    if (r.id() == null) continue;
                    // For broad hashtags, require caption to mention the keyword.
                    // The specific hashtag is trusted as-is (a #loadbalancing post IS about load balancing).
                    if (!tag.equals(specificTag) && !captionMatchesKeyword(r.caption(), keywordTokens)) continue;
                    if (seenIds.add(r.id())) {
                        collected.add(r);
                    }
                }
            } catch (Exception e) {
                log.warn("Hashtag search failed for #{}: {}", tag, e.getMessage());
                errors.add(e.getMessage());
            }
        }

        // 3. Sort by most recent, cap at limit
        List<InspirationPost> posts = collected.stream()
                .sorted(Comparator.comparing(r -> r.timestamp() == null ? Instant.EPOCH : r.timestamp(),
                        Comparator.reverseOrder()))
                .limit(limit)
                .map(r -> new InspirationPost(
                        r.id(),
                        r.caption(),
                        snippet(r.caption()),
                        r.permalink(),
                        r.thumbnailUrl(),
                        r.timestamp(),
                        "#" + r.hashtag()))
                .toList();

        String note;
        if (!posts.isEmpty()) {
            note = "Showing top public reels from Instagram hashtags. View counts are not available for other creators' posts.";
        } else if (!errors.isEmpty()) {
            String firstError = errors.get(0);
            if (firstError != null && (firstError.contains("200") || firstError.contains("permission") || firstError.contains("OAuthException"))) {
                note = "Instagram hashtag search requires a Business or Creator account. API error: " + firstError;
            } else if (firstError != null && firstError.contains("100")) {
                note = "Instagram hashtag search rate limit reached (30 unique hashtags per week per account). Try again later.";
            } else {
                note = "Instagram API error while searching hashtags: " + firstError;
            }
        } else {
            note = "No public reels found for these hashtags. Instagram may not have indexed them yet, or the topic is too niche.";
        }

        return new InspirationResult(keyword, hashtags.stream().map(t -> "#" + t).toList(), posts, note);
    }

    // ── hashtag generation ────────────────────────────────────────────────

    private List<String> generateHashtags(String keyword) {
        if (!groqApiKey.isBlank()) {
            try {
                return generateHashtagsViaGroq(keyword);
            } catch (Exception e) {
                log.debug("Groq hashtag generation failed: {}", e.getMessage());
            }
        }
        // Fallback: simple normalization
        return fallbackHashtags(keyword);
    }

    private List<String> generateHashtagsViaGroq(String keyword) throws Exception {
        String prompt = """
                Given the topic "%s", generate 5 relevant Instagram hashtags that creators use when posting short videos (Reels) about this topic.
                Rules:
                - Return ONLY a JSON array of strings, no # prefix, all lowercase, no spaces.
                - Start with the most specific hashtag for this exact topic.
                - Include 1-2 broader category hashtags (e.g. for "kubernetes" include "devops").
                - No generic hashtags like "reels", "instagram", "viral", "trending".
                - Maximum 30 characters per hashtag.
                Example for "kubernetes": ["kubernetes","k8s","devops","cloudnative","containerization"]
                """.formatted(keyword);

        ObjectNode msg = json.createObjectNode().put("role", "user").put("content", prompt);
        ObjectNode body = json.createObjectNode()
                .put("model", groqModel)
                .put("max_tokens", 80)
                .put("temperature", 0.3);
        body.set("messages", json.createArrayNode().add(msg));

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(GROQ_URL))
                .header("Authorization", "Bearer " + groqApiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();

        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) throw new RuntimeException("HTTP " + resp.statusCode());

        String content = json.readTree(resp.body())
                .path("choices").path(0).path("message").path("content").asText();

        int s = content.indexOf('['), e = content.lastIndexOf(']');
        if (s >= 0 && e > s) {
            JsonNode arr = json.readTree(content.substring(s, e + 1));
            List<String> tags = new ArrayList<>();
            arr.forEach(node -> {
                String t = node.asText("").toLowerCase().replaceAll("[^a-z0-9_]", "");
                if (!t.isBlank() && t.length() <= 30) tags.add(t);
            });
            if (!tags.isEmpty()) return tags;
        }
        return fallbackHashtags(keyword);
    }

    private static List<String> fallbackHashtags(String keyword) {
        // Normalize: "load balancer" → "loadbalancer", "load_balancer"
        String base = keyword.toLowerCase().replaceAll("[^a-z0-9]", "");
        String underscored = keyword.toLowerCase().replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
        List<String> tags = new ArrayList<>(List.of(base));
        if (!underscored.equals(base)) tags.add(underscored);
        // Add "tech" and "shortsvideo" as broad fallbacks
        tags.add("techreels");
        return tags;
    }

    private static boolean captionMatchesKeyword(String caption, Set<String> keywordTokens) {
        if (caption == null || keywordTokens.isEmpty()) return false;
        String lower = caption.toLowerCase();
        return keywordTokens.stream().anyMatch(lower::contains);
    }

    private static String snippet(String caption) {
        if (caption == null) return null;
        // Strip hashtag block at the end
        String clean = caption.replaceAll("(?m)^(#\\w+\\s*)+$", "").trim();
        return clean.length() <= 180 ? clean : clean.substring(0, 177) + "…";
    }
}
