package com.creatorcoach.instagram;

import com.creatorcoach.config.AppProperties;
import com.creatorcoach.instagram.InstagramModels.*;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Supplier;

/**
 * Thin wrapper over the Instagram API. Two login modes, same data calls:
 * <ul>
 *   <li><b>Instagram login</b> (default): instagram.com OAuth, host graph.instagram.com.</li>
 *   <li><b>Facebook / Unified login</b> (when {@code IG_CONFIG_ID} is set): Facebook Login for Business with a
 *       configuration, host graph.facebook.com. Meta only offers this to newer apps.</li>
 * </ul>
 * Docs: https://developers.facebook.com/docs/instagram-platform
 */
@Component
public class InstagramClient {

    /** Result of a completed login: a token, when it expires (null = never) and the Instagram account. */
    public record LoginResult(String accessToken, Instant expiresAt, Profile profile) {}

    private static final Logger log = LoggerFactory.getLogger(InstagramClient.class);

    /** Section 3: instagram_business_manage_comments added for CTA comment counting. */
    public static final String SCOPES =
            "instagram_business_basic,instagram_business_manage_insights,instagram_business_manage_comments";

    /** Reel metrics requested in one call. Metrics Meta marks "in development" may be missing, so we fall back per metric. */
    public static final List<String> REEL_METRICS = List.of(
            "views", "reach", "likes", "comments", "shares", "saved", "reposts",
            "ig_reels_avg_watch_time", "reels_skip_rate",
            "follows", "profile_visits");   // Section 3: new engagement metrics

    private static final DateTimeFormatter IG_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssZ");

    private final RestClient rest;
    private final AppProperties.Instagram cfg;
    private final ZoneId onlineFollowersZone;

    public InstagramClient(RestClient instagramRestClient, AppProperties props) {
        this.rest = instagramRestClient;
        this.cfg = props.instagram();
        this.onlineFollowersZone = ZoneId.of(cfg.onlineFollowersZone());
    }

    // ---------- OAuth ----------

    public URI authorizeUrl(String state) {
        if (cfg.configId() != null && !cfg.configId().isBlank()) {
            return UriComponentsBuilder.fromUriString("https://www.facebook.com/" + cfg.graphVersion() + "/dialog/oauth")
                    .queryParam("client_id", cfg.clientId())
                    .queryParam("redirect_uri", cfg.redirectUri())
                    .queryParam("config_id", cfg.configId())
                    .queryParam("response_type", "code")
                    .queryParam("override_default_response_type", "true")
                    .queryParam("state", state)
                    .encode().build().toUri();
        }
        return UriComponentsBuilder.fromUriString("https://www.instagram.com/oauth/authorize")
                .queryParam("client_id", cfg.clientId())
                .queryParam("redirect_uri", cfg.redirectUri())
                .queryParam("response_type", "code")
                .queryParam("scope", SCOPES)
                .queryParam("state", state)
                .encode().build().toUri();
    }

    /** Turns the OAuth code into a stored-ready token plus the Instagram account it can read. */
    public LoginResult login(String code) {
        Instant now = Instant.now();
        if (cfg.configId() == null || cfg.configId().isBlank()) {
            ShortLivedToken shortToken = exchangeCode(code);
            LongLivedToken longToken = exchangeForLongLived(shortToken.accessToken());
            return new LoginResult(longToken.accessToken(), now.plusSeconds(longToken.expiresInSeconds()),
                    me(longToken.accessToken(), null));
        }
        // Facebook Login for Business (config_id): exchange via graph.facebook.com
        JsonNode t = get(UriComponentsBuilder.fromUriString(
                        "https://graph.facebook.com/" + cfg.graphVersion() + "/oauth/access_token")
                .queryParam("client_id", cfg.clientId())
                .queryParam("client_secret", cfg.clientSecret())
                .queryParam("redirect_uri", cfg.redirectUri())
                .queryParam("code", code));
        String token = t.path("access_token").asText();
        long expiresIn = t.path("expires_in").asLong(0);
        Instant expiresAt = expiresIn > 0 ? now.plusSeconds(expiresIn) : null;
        String igUserId = findInstagramAccount(token);
        return new LoginResult(token, expiresAt, me(token, igUserId));
    }

    /**
     * The Instagram professional account this token was granted. Read from the token's granular scopes,
     * falling back to the Instagram account linked to one of the user's Facebook Pages.
     */
    private String findInstagramAccount(String token) {
        JsonNode dbg = get(UriComponentsBuilder.fromUriString("https://graph.facebook.com/" + cfg.graphVersion() + "/debug_token")
                .queryParam("input_token", token)
                .queryParam("access_token", cfg.clientId() + "|" + cfg.clientSecret()));
        JsonNode scopes = dbg.path("data").path("granular_scopes");
        log.info("Login granted scopes: {}", scopes); // scope names + asset ids only, no token
        for (JsonNode scope : scopes) {
            String name = scope.path("scope").asText();
            if (name.startsWith("instagram")) {
                JsonNode ids = scope.path("target_ids");
                if (ids.isArray() && !ids.isEmpty()) return ids.get(0).asText();
            }
        }
        // Older style: Instagram account linked to one of the user's Facebook Pages
        try {
            JsonNode pages = get(graph("/me/accounts")
                    .queryParam("fields", "instagram_business_account")
                    .queryParam("access_token", token));
            for (JsonNode p : pages.path("data")) {
                String id = p.path("instagram_business_account").path("id").asText(null);
                if (id != null) return id;
            }
        } catch (InstagramApiException e) {
            log.info("No Page-linked Instagram account: {}", e.getMessage());
        }
        // System-user tokens (Unified login / business configurations) don't list assets in the scopes:
        // find the client business, then its Instagram accounts.
        List<String> notes = new ArrayList<>();
        String igFromBusiness = instagramFromBusiness(token, notes);
        if (igFromBusiness != null) return igFromBusiness;
        List<String> granted = new ArrayList<>();
        for (JsonNode s : scopes) {
            JsonNode ids = s.path("target_ids");
            granted.add(s.path("scope").asText() + (ids.isArray() && !ids.isEmpty() ? "→" + ids.size() + " asset(s)" : ""));
        }
        throw new IllegalArgumentException("No Instagram professional account was shared during login. "
                + "Connect again and select your Instagram account (it must be a Creator or Business account). "
                + "Granted: " + (granted.isEmpty() ? "nothing" : String.join(", ", granted))
                + "; token type: " + dbg.path("data").path("type").asText("?")
                + ". Lookups: " + String.join(" | ", notes));
    }

    private String instagramFromBusiness(String token, List<String> notes) {
        List<String> businessIds = new ArrayList<>();
        try {
            JsonNode me = get(graph("/me").queryParam("fields", "id,client_business_id").queryParam("access_token", token));
            String b = me.path("client_business_id").asText(null);
            if (b != null) businessIds.add(b);
            notes.add("me=" + me.path("id").asText("?") + " client_business_id=" + (b == null ? "none" : b));
        } catch (InstagramApiException e) {
            log.info("client_business_id lookup failed: {}", e.getMessage());
            notes.add("client_business_id: " + brief(e));
        }
        try {
            for (JsonNode b : get(graph("/me/businesses").queryParam("fields", "id").queryParam("access_token", token)).path("data")) {
                if (!businessIds.contains(b.path("id").asText())) businessIds.add(b.path("id").asText());
            }
        } catch (InstagramApiException e) {
            log.info("/me/businesses lookup failed: {}", e.getMessage());
            notes.add("/me/businesses: " + brief(e));
        }
        for (String biz : businessIds) {
            for (String edge : List.of("instagram_business_accounts", "owned_instagram_accounts", "client_instagram_accounts")) {
                try {
                    JsonNode res = get(graph("/" + biz + "/" + edge).queryParam("fields", "id,username").queryParam("access_token", token));
                    notes.add(edge + ": " + res.path("data").size() + " found");
                    for (JsonNode a : res.path("data")) {
                        String id = a.path("id").asText(null);
                        if (id != null) {
                            log.info("Instagram account @{} found via business {} /{}", a.path("username").asText("?"), biz, edge);
                            return id;
                        }
                    }
                } catch (InstagramApiException e) {
                    log.info("/{}/{} lookup failed: {}", biz, edge, e.getMessage());
                    notes.add(edge + ": " + brief(e));
                }
            }
        }
        log.info("No Instagram account found via businesses {}", businessIds);
        return null;
    }

    /** Meta's error message only, e.g. "(#100) Tried accessing nonexisting field". */
    private static String brief(InstagramApiException e) {
        String m = String.valueOf(e.getMessage());
        int i = m.indexOf("\"message\":\"");
        if (i >= 0) {
            int j = m.indexOf('"', i + 11);
            return m.substring(i + 11, j > i ? j : Math.min(m.length(), i + 131));
        }
        return m.length() > 120 ? m.substring(0, 120) : m;
    }

    public ShortLivedToken exchangeCode(String code) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("client_id", cfg.clientId());
        form.add("client_secret", cfg.clientSecret());
        form.add("grant_type", "authorization_code");
        form.add("redirect_uri", cfg.redirectUri());
        form.add("code", code);

        JsonNode body = call(() -> rest.post()
                .uri("https://api.instagram.com/oauth/access_token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(JsonNode.class));

        // Response is either {access_token, user_id} or {data:[{access_token, user_id, permissions}]}
        JsonNode n = body.has("data") && body.get("data").isArray() ? body.get("data").get(0) : body;
        return new ShortLivedToken(n.path("access_token").asText(), n.path("user_id").asText());
    }

    public LongLivedToken exchangeForLongLived(String shortToken) {
        URI uri = UriComponentsBuilder.fromUriString("https://graph.instagram.com/access_token")
                .queryParam("grant_type", "ig_exchange_token")
                .queryParam("client_secret", cfg.clientSecret())
                .queryParam("access_token", shortToken)
                .encode().build().toUri();
        JsonNode body = get(uri);
        return new LongLivedToken(body.path("access_token").asText(), body.path("expires_in").asLong(0));
    }

    public LongLivedToken refreshLongLived(String longToken) {
        URI uri = UriComponentsBuilder.fromUriString("https://graph.instagram.com/refresh_access_token")
                .queryParam("grant_type", "ig_refresh_token")
                .queryParam("access_token", longToken)
                .encode().build().toUri();
        JsonNode body = get(uri);
        return new LongLivedToken(body.path("access_token").asText(), body.path("expires_in").asLong(0));
    }

    // ---------- Data ----------

    public Profile me(String token, String igUserId) {
        UriComponentsBuilder b = fbMode() && igUserId != null
                ? graph("/" + igUserId).queryParam("fields", "id,username,followers_count,media_count")
                : graph("/me").queryParam("fields", "user_id,username,account_type,followers_count,media_count");
        JsonNode n = get(b.queryParam("access_token", token));
        return new Profile(
                n.path("user_id").asText(n.path("id").asText()),
                n.path("username").asText(null),
                n.path("account_type").asText(null),
                n.hasNonNull("followers_count") ? n.get("followers_count").asLong() : null,
                n.hasNonNull("media_count") ? n.get("media_count").asLong() : null);
    }

    /** Lists the account's media and keeps only Reels. Section 2: also requests media_url for ffprobe. */
    public List<Media> listReels(String token, String igUserId) {
        List<Media> out = new ArrayList<>();
        URI next = graph(fbMode() && igUserId != null ? "/" + igUserId + "/media" : "/me/media")
                .queryParam("fields", "id,media_type,media_product_type,caption,timestamp,permalink,thumbnail_url,media_url")
                .queryParam("limit", 25)
                .queryParam("access_token", token)
                .encode().build().toUri();

        for (int page = 0; page < cfg.maxMediaPages() && next != null; page++) {
            JsonNode body = get(next);
            for (JsonNode m : body.path("data")) {
                if (!"REELS".equals(m.path("media_product_type").asText())) continue;
                out.add(new Media(
                        m.path("id").asText(),
                        m.path("media_product_type").asText(),
                        m.path("caption").asText(null),
                        OffsetDateTime.parse(m.path("timestamp").asText(), IG_TIME).toInstant(),
                        m.path("permalink").asText(null),
                        m.path("thumbnail_url").asText(null),
                        m.path("media_url").asText(null)));  // Section 2
            }
            String nextUrl = body.path("paging").path("next").asText(null);
            next = nextUrl == null ? null : URI.create(nextUrl);
        }
        return out;
    }

    /**
     * Returns metric name -> value. Metrics Instagram doesn't return are absent (never 0).
     * If the batch call fails (e.g. one metric unsupported for this media), each metric is fetched alone.
     */
    public Map<String, Double> reelInsights(String token, String mediaId) {
        try {
            return parseInsights(fetchInsights(token, mediaId, String.join(",", REEL_METRICS)));
        } catch (InstagramApiException e) {
            if (e.getStatus() == 401 || e.getStatus() == 403) throw e;
            log.info("Batch insights failed for media {} ({}), retrying per metric", mediaId, e.getMessage());
        }
        Map<String, Double> out = new LinkedHashMap<>();
        for (String metric : REEL_METRICS) {
            try {
                out.putAll(parseInsights(fetchInsights(token, mediaId, metric)));
            } catch (InstagramApiException e) {
                log.debug("Metric {} unavailable for media {}: {}", metric, mediaId, e.getMessage());
            }
        }
        return out;
    }

    /**
     * Section 3 — fetches the text of all comments on a reel.
     * Requires instagram_business_manage_comments scope.
     * Returns an empty list (not null) on any error.
     */
    public List<String> reelComments(String token, String mediaId) {
        try {
            JsonNode body = get(graph("/" + mediaId + "/comments")
                    .queryParam("fields", "text")
                    .queryParam("limit", 100)
                    .queryParam("access_token", token));
            List<String> texts = new ArrayList<>();
            for (JsonNode c : body.path("data")) {
                String t = c.path("text").asText(null);
                if (t != null) texts.add(t);
            }
            return texts;
        } catch (InstagramApiException e) {
            log.debug("Comments unavailable for media {}: {}", mediaId, e.getMessage());
            return List.of();
        }
    }

    /** online_followers for roughly the last 30 days (Instagram's own limit). */
    public List<OnlineFollowersDay> onlineFollowers(String token, String igUserId) {
        JsonNode body = get(graph("/" + igUserId + "/insights")
                .queryParam("metric", "online_followers")
                .queryParam("period", "lifetime")
                .queryParam("access_token", token));

        List<OnlineFollowersDay> days = new ArrayList<>();
        for (JsonNode metric : body.path("data")) {
            for (JsonNode v : metric.path("values")) {
                JsonNode value = v.path("value");
                if (!value.isObject() || value.isEmpty()) continue;
                // end_time marks the end of the day the counts cover
                LocalDate day = OffsetDateTime.parse(v.path("end_time").asText(), IG_TIME)
                        .atZoneSameInstant(onlineFollowersZone).minusSeconds(1).toLocalDate();
                Map<Integer, Long> counts = new TreeMap<>();
                for (Map.Entry<String, JsonNode> e : value.properties()) {
                    counts.put(Integer.parseInt(e.getKey()), e.getValue().asLong());
                }
                days.add(new OnlineFollowersDay(day, counts));
            }
        }
        return days;
    }

    // ---------- Hashtag inspiration ----------

    /**
     * Returns the Instagram hashtag ID for a given tag (without #).
     * Uses graph.facebook.com — the hashtag search API is only on the Graph API, not Basic Display.
     * Rate limit: 30 unique hashtags per Business account per week.
     */
    public String hashtagId(String token, String igUserId, String tag) {
        JsonNode body = get(UriComponentsBuilder
                .fromUriString("https://graph.facebook.com/" + cfg.graphVersion() + "/ig_hashtag_search")
                .queryParam("user_id", igUserId)
                .queryParam("q", tag)
                .queryParam("access_token", token));
        JsonNode data = body.path("data");
        if (data.isArray() && !data.isEmpty()) return data.get(0).path("id").asText(null);
        log.info("ig_hashtag_search returned no data for #{}, response: {}", tag, body);
        return null;
    }

    /**
     * Returns video posts for a hashtag: fetches both top_media and recent_media and merges them.
     * top_media gives high-engagement posts; recent_media fills in when top_media has no videos
     * (common for technical topics where top posts tend to be image infographics).
     */
    public List<InstagramModels.InspirationReel> topHashtagReels(String token, String igUserId,
                                                                  String hashtagId, String hashtag) {
        List<InstagramModels.InspirationReel> top = fetchHashtagMedia(token, igUserId, hashtagId, hashtag, "top_media");
        List<InstagramModels.InspirationReel> recent = fetchHashtagMedia(token, igUserId, hashtagId, hashtag, "recent_media");

        // Merge: top first (higher quality), then any recent posts not already in top
        Set<String> seen = new LinkedHashSet<>();
        List<InstagramModels.InspirationReel> merged = new ArrayList<>();
        for (InstagramModels.InspirationReel r : top) {
            if (seen.add(r.id())) merged.add(r);
        }
        for (InstagramModels.InspirationReel r : recent) {
            if (seen.add(r.id())) merged.add(r);
        }
        return merged;
    }

    private List<InstagramModels.InspirationReel> fetchHashtagMedia(String token, String igUserId,
                                                                     String hashtagId, String hashtag, String edge) {
        try {
            JsonNode body = get(UriComponentsBuilder
                    .fromUriString("https://graph.facebook.com/" + cfg.graphVersion() + "/" + hashtagId + "/" + edge)
                    .queryParam("user_id", igUserId)
                    .queryParam("fields", "id,caption,permalink,media_url,timestamp,media_type")
                    .queryParam("access_token", token));

            List<InstagramModels.InspirationReel> out = new ArrayList<>();
            for (JsonNode m : body.path("data")) {
                String type = m.path("media_type").asText("");
                if (!type.isEmpty() && !"VIDEO".equals(type)) continue;
                String ts = m.path("timestamp").asText(null);
                Instant instant = ts != null ? OffsetDateTime.parse(ts, IG_TIME).toInstant() : null;
                out.add(new InstagramModels.InspirationReel(
                        m.path("id").asText(),
                        m.path("caption").asText(null),
                        m.path("permalink").asText(null),
                        m.path("media_url").asText(null),
                        instant, hashtag));
            }
            return out;
        } catch (InstagramApiException e) {
            log.warn("{} failed for hashtag {} ({}): {}", edge, hashtag, hashtagId, e.getMessage());
            return List.of();
        }
    }

    // ---------- helpers ----------

    private JsonNode fetchInsights(String token, String mediaId, String metrics) {
        return get(graph("/" + mediaId + "/insights")
                .queryParam("metric", metrics)
                .queryParam("access_token", token));
    }

    private static Map<String, Double> parseInsights(JsonNode body) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (JsonNode m : body.path("data")) {
            String name = m.path("name").asText();
            JsonNode value = null;
            if (m.path("values").isArray() && !m.path("values").isEmpty()) {
                value = m.path("values").get(0).path("value");
            } else if (m.has("total_value")) {
                value = m.path("total_value").path("value");
            }
            if (value != null && value.isNumber()) out.put(name, value.asDouble());
        }
        return out;
    }

    private boolean fbMode() {
        return cfg.configId() != null && !cfg.configId().isBlank();
    }

    private UriComponentsBuilder graph(String path) {
        String host = fbMode() ? "https://graph.facebook.com/" : "https://graph.instagram.com/";
        return UriComponentsBuilder.fromUriString(host + cfg.graphVersion() + path);
    }

    private JsonNode get(UriComponentsBuilder b) {
        // build() then encode(): values are encoded as data, so braces etc. are never read as URI templates
        return get(b.build().encode().toUri());
    }

    private JsonNode get(URI uri) {
        return call(() -> rest.get().uri(uri).retrieve().body(JsonNode.class));
    }

    private static JsonNode call(Supplier<JsonNode> request) {
        try {
            JsonNode body = request.get();
            if (body == null) throw new InstagramApiException("Empty response from Instagram", 502);
            return body;
        } catch (RestClientResponseException e) {
            throw new InstagramApiException("Instagram API " + e.getStatusCode().value() + ": "
                    + e.getResponseBodyAsString(), e.getStatusCode().value());
        }
    }
}
