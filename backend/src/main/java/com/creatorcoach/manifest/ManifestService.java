package com.creatorcoach.manifest;

import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.domain.IgReel;
import com.creatorcoach.feedback.domain.ReelGenome;
import com.creatorcoach.feedback.repo.ReelGenomeRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.creatorcoach.service.NotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Section 1 — imports {@code .reel.json} manifests, auto-matches them to Instagram reels,
 * and applies genome genes from the manifest (source = "manifest"); manual edits win.
 */
@Service
public class ManifestService {

    private static final Logger log = LoggerFactory.getLogger(ManifestService.class);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    public record ImportResult(List<ReelManifest> imported, List<ReelManifest> autoLinked,
                               List<ReelManifest> ambiguous) {}

    private final ReelManifestRepository manifests;
    private final IgReelRepository reels;
    private final ReelGenomeRepository genomes;
    private final ObjectMapper json;

    public ManifestService(ReelManifestRepository manifests, IgReelRepository reels,
                           ReelGenomeRepository genomes, ObjectMapper json) {
        this.manifests = manifests;
        this.reels = reels;
        this.genomes = genomes;
        this.json = json;
    }

    /** Parse and import one manifest JSON byte array; attempt auto-match immediately. */
    @Transactional
    public ReelManifest importOne(IgAccount account, byte[] bytes) throws Exception {
        JsonNode doc = json.readTree(bytes);
        ReelManifest m = parse(doc, account);
        manifests.save(m);

        List<IgReel> reelList = reels.findByAccountIdOrderByPostedAtDesc(account.getId());
        autoMatch(m, reelList).ifPresent(match -> link(m, match, m.getDurationSec() != null
                && matchByDuration(match, m.getDurationSec()) ? "duration" : "caption"));
        return m;
    }

    /** Import multiple manifest files in one call; returns per-file results. */
    @Transactional
    public ImportResult importAll(IgAccount account, List<byte[]> files) {
        List<ReelManifest> imported = new ArrayList<>(), autoLinked = new ArrayList<>(), ambiguous = new ArrayList<>();
        List<IgReel> reelList = reels.findByAccountIdOrderByPostedAtDesc(account.getId());

        for (byte[] bytes : files) {
            try {
                JsonNode doc = json.readTree(bytes);
                ReelManifest m = parse(doc, account);
                manifests.save(m);
                imported.add(m);

                List<IgReel> candidates = findCandidates(m, reelList);
                if (candidates.size() == 1) {
                    link(m, candidates.get(0), matchMethod(m, candidates.get(0)));
                    autoLinked.add(m);
                } else if (candidates.size() > 1) {
                    ambiguous.add(m);
                }
            } catch (Exception e) {
                log.warn("Failed to parse manifest: {}", e.getMessage());
            }
        }
        return new ImportResult(imported, autoLinked, ambiguous);
    }

    /** Manually link or re-link a manifest to a reel. */
    @Transactional
    public ReelManifest linkManual(Long manifestId, Long reelId) {
        ReelManifest m = manifests.findById(manifestId)
                .orElseThrow(() -> new NotFoundException("Manifest not found"));
        IgReel reel = reels.findById(reelId)
                .orElseThrow(() -> new NotFoundException("Reel not found"));
        link(m, reel, "manual");
        return m;
    }

    // ── matching ──────────────────────────────────────────────────────────

    Optional<IgReel> autoMatch(ReelManifest m, List<IgReel> reelList) {
        List<IgReel> candidates = findCandidates(m, reelList);
        return candidates.size() == 1 ? Optional.of(candidates.get(0)) : Optional.empty();
    }

    List<IgReel> findCandidates(ReelManifest m, List<IgReel> reelList) {
        List<IgReel> byDuration = new ArrayList<>(), byCaption = new ArrayList<>();
        for (IgReel r : reelList) {
            if (m.getDurationSec() != null && matchByDuration(r, m.getDurationSec())) byDuration.add(r);
            if (m.getTopic() != null && matchByCaption(r, m.getTopic())) byCaption.add(r);
        }
        // Intersection first (highest confidence)
        List<IgReel> both = new ArrayList<>(byDuration);
        both.retainAll(byCaption);
        if (!both.isEmpty()) return both;
        // Duration match alone (precise)
        if (!byDuration.isEmpty()) return byDuration;
        // Caption match alone
        return byCaption;
    }

    boolean matchByDuration(IgReel reel, double manifestDurationSec) {
        return reel.getDurationSec() != null
                && Math.abs(reel.getDurationSec() - manifestDurationSec) <= 1.0;
    }

    boolean matchByCaption(IgReel reel, String topic) {
        if (reel.getCaption() == null || topic == null) return false;
        // Case-insensitive word-boundary check for any word in the topic
        String lowerCaption = reel.getCaption().toLowerCase(Locale.ROOT);
        for (String word : topic.toLowerCase(Locale.ROOT).split("\\s+")) {
            if (word.length() >= 3 && lowerCaption.contains(word)) return true;
        }
        return false;
    }

    private String matchMethod(ReelManifest m, IgReel reel) {
        boolean byDur = m.getDurationSec() != null && matchByDuration(reel, m.getDurationSec());
        boolean byCap = m.getTopic() != null && matchByCaption(reel, m.getTopic());
        if (byDur && byCap) return "duration+caption";
        if (byDur) return "duration";
        return "caption";
    }

    // ── linking ───────────────────────────────────────────────────────────

    private void link(ReelManifest m, IgReel reel, String method) {
        m.setReel(reel);
        m.setLinkedAt(Instant.now());
        m.setMatchMethod(method);
        applyToReel(reel, m);
        applyGenome(reel, m);
        log.info("Manifest {} linked to reel {} via {}", m.getId(), reel.getId(), method);
    }

    /** Fills IgReel fields from the manifest (duration, CTA, series, cover). */
    void applyToReel(IgReel reel, ReelManifest m) {
        // Duration: manifest wins over manual, ffprobe wins over manifest
        if ("manual".equals(reel.getDurationSource()) || reel.getDurationSource() == null) {
            if (m.getDurationSec() != null) {
                reel.setDurationSec(m.getDurationSec());
                reel.setDurationSource("manifest");
            }
        }
        if (m.getCtaKeyword() != null)   reel.setCtaKeyword(m.getCtaKeyword());
        if (m.getCtaPlacement() != null) reel.setCtaPlacement(m.getCtaPlacement());
        if (m.getCoverKind() != null)    reel.setCoverKind(m.getCoverKind());
        if (m.getSeriesName() != null)   reel.setSeriesName(m.getSeriesName());
        if (m.getSeriesPart() != null)   reel.setSeriesPart(m.getSeriesPart());
        if (m.getSeriesNext() != null)   reel.setSeriesNext(m.getSeriesNext());
        reels.save(reel);
    }

    /** Fills genome genes from manifest genes. Manual genes (source = "manual") are never overwritten. */
    void applyGenome(IgReel reel, ReelManifest m) {
        if (m.getGenesJson() == null) return;
        ReelGenome g = genomes.findByReelId(reel.getId()).orElseGet(() -> {
            ReelGenome ng = new ReelGenome();
            ng.setReel(reel);
            return ng;
        });

        Map<String, String> sources = readSources(g);

        try {
            JsonNode genes = json.readTree(m.getGenesJson());
            applyGene(g, sources, "hookType",           genes.path("hook_type").asText(null));
            applyGene(g, sources, "format",              genes.path("format").asText(null));
            applyGene(g, sources, "firstFrameDensity",  genes.path("first_frame").asText(null));
            applyGeneDouble(g, sources, "voicePaceWps", genes.path("voice_pace_wps"));
            applyGeneInt(g, sources, "conceptsPerReel",  genes.path("concepts"));
            applyGeneInt(g, sources, "answerCardAtPct",  genes.path("answer_card_at_pct"));
            applyGene(g, sources, "ending",              genes.path("ending").asText(null));
            applyGene(g, sources, "lengthBucket",        normaliseLengthBucket(genes.path("length_bucket").asText(null)));
            // cover: derived from manifest top-level coverKind
            String coverFrame = coverKindToFrame(m.getCoverKind());
            if (coverFrame != null) applyGene(g, sources, "coverFrame", coverFrame);
        } catch (Exception e) {
            log.warn("Error applying genome from manifest {}: {}", m.getId(), e.getMessage());
        }

        // post_slot: always derived from real posting time, never from manifest
        if (reel.getPostedAt() != null) {
            int hour = reel.getPostedAt().atZone(IST).getHour();
            g.setPostSlot(postSlot(hour));
            g.setPostHourIst(hour);
            sources.put("postSlot", "derived");
        }

        g.setGeneSources(writeSources(sources));
        genomes.save(g);
    }

    // ── gene helpers ──────────────────────────────────────────────────────

    private void applyGene(ReelGenome g, Map<String, String> sources, String gene, String value) {
        if (value == null || value.isEmpty()) return;
        if ("manual".equals(sources.get(gene))) return; // manual wins
        switch (gene) {
            case "hookType"          -> g.setHookType(value);
            case "format"            -> g.setFormat(value);
            case "firstFrameDensity" -> g.setFirstFrameDensity(value);
            case "ending"            -> g.setEnding(value);
            case "lengthBucket"      -> g.setLengthBucket(value);
            case "coverFrame"        -> g.setCoverFrame(value);
            case "postSlot"          -> g.setPostSlot(value);
        }
        sources.put(gene, "manifest");
    }

    private void applyGeneDouble(ReelGenome g, Map<String, String> sources, String gene, JsonNode node) {
        if (node.isMissingNode() || node.isNull()) return;
        if ("manual".equals(sources.get(gene))) return;
        if ("voicePaceWps".equals(gene)) g.setVoicePaceWps(node.asDouble());
        sources.put(gene, "manifest");
    }

    private void applyGeneInt(ReelGenome g, Map<String, String> sources, String gene, JsonNode node) {
        if (node.isMissingNode() || node.isNull()) return;
        if ("manual".equals(sources.get(gene))) return;
        switch (gene) {
            case "conceptsPerReel" -> g.setConceptsPerReel(node.asInt());
            case "answerCardAtPct" -> g.setAnswerCardAtPct(node.asInt());
        }
        sources.put(gene, "manifest");
    }

    // ── parsing ───────────────────────────────────────────────────────────

    private ReelManifest parse(JsonNode doc, IgAccount account) throws Exception {
        ReelManifest m = new ReelManifest();
        m.setAccount(account);
        m.setImportedAt(Instant.now());
        m.setManifestVersion(doc.path("manifestVersion").asInt(1));
        m.setAccountHandle(doc.path("account").asText(null));
        m.setTitle(doc.path("title").asText(null));
        m.setTopic(doc.path("topic").asText(null));

        JsonNode series = doc.path("series");
        if (!series.isMissingNode()) {
            m.setSeriesName(series.path("name").asText(null));
            m.setSeriesPart(series.path("part").isMissingNode() ? null : series.path("part").asInt());
            m.setSeriesNext(series.path("next").asText(null));
        }

        if (doc.has("durationSec"))   m.setDurationSec(doc.path("durationSec").asDouble());
        if (doc.has("fps"))           m.setFps(doc.path("fps").asInt());
        if (doc.has("width"))         m.setWidth(doc.path("width").asInt());
        if (doc.has("height"))        m.setHeight(doc.path("height").asInt());
        if (doc.has("coverTimeSec"))  m.setCoverTimeSec(doc.path("coverTimeSec").asDouble());
        m.setCoverKind(doc.path("coverKind").asText(null));
        m.setCtaKeyword(doc.path("ctaKeyword").isMissingNode() || doc.path("ctaKeyword").isNull()
                ? null : doc.path("ctaKeyword").asText());
        if (doc.has("ctaPlacement"))  m.setCtaPlacement(json.writeValueAsString(doc.path("ctaPlacement")));
        if (doc.has("genes"))         m.setGenesJson(json.writeValueAsString(doc.path("genes")));
        if (doc.has("beats"))         m.setBeatsJson(json.writeValueAsString(doc.path("beats")));
        if (doc.has("criticPrediction")) m.setCriticPredictionJson(json.writeValueAsString(doc.path("criticPrediction")));
        return m;
    }

    // ── utilities ─────────────────────────────────────────────────────────

    static String postSlot(int hourIst) {
        if (hourIst >= 6  && hourIst < 12) return "morning";
        if (hourIst >= 12 && hourIst < 17) return "afternoon";
        if (hourIst >= 17 && hourIst < 22) return "evening";
        return "night";
    }

    static String coverKindToFrame(String coverKind) {
        if (coverKind == null) return null;
        return switch (coverKind) {
            case "hook"        -> "hook";
            case "mid"         -> "mid";
            case "cheat_sheet",
                 "end"         -> "end";
            default            -> null;
        };
    }

    static String normaliseLengthBucket(String manifestBucket) {
        if (manifestBucket == null) return null;
        // Manifest uses "40-45" ranges; use the midpoint to pick the genome bucket.
        try {
            String[] parts = manifestBucket.split("-");
            double lo = Double.parseDouble(parts[0].trim());
            double hi = parts.length > 1 ? Double.parseDouble(parts[1].trim()) : lo;
            double mid = (lo + hi) / 2.0;
            if (mid <= 20)  return "<=20s";
            if (mid <= 35)  return "21-35s";
            if (mid <= 50)  return "36-50s";
            if (mid <= 75)  return "51-75s";
            return ">75s";
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> readSources(ReelGenome g) {
        if (g.getGeneSources() == null) return new HashMap<>();
        try {
            return json.readValue(g.getGeneSources(), Map.class);
        } catch (Exception e) {
            return new HashMap<>();
        }
    }

    private String writeSources(Map<String, String> sources) {
        try { return json.writeValueAsString(sources); } catch (Exception e) { return "{}"; }
    }
}
