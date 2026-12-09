package com.creatorcoach.manifest;

import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.domain.IgReel;
import com.creatorcoach.feedback.domain.ReelGenome;
import com.creatorcoach.feedback.repo.ReelGenomeRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/**
 * Section 1 — ManifestService: parsing, matching, genome application, post_slot derivation.
 */
class ManifestServiceTest {

    private ManifestService service;
    private ReelManifestRepository manifestRepo;
    private IgReelRepository reelRepo;
    private ReelGenomeRepository genomeRepo;

    private static final String SAMPLE_MANIFEST = """
            {
              "manifestVersion": 1,
              "account": "techkahanii",
              "title": "TechKahani 10 Load Balancer",
              "topic": "load balancer",
              "series": {"name": "System Design", "part": 3, "next": "Auto Scaling"},
              "durationSec": 41.2,
              "fps": 30, "width": 1080, "height": 1920,
              "coverTimeSec": 37.0,
              "coverKind": "cheat_sheet",
              "ctaKeyword": "LB",
              "ctaPlacement": ["caption"],
              "genes": {
                "hook_type": "interview_question",
                "format": "diagram_build",
                "first_frame": "text+visual",
                "voice_pace_wps": 2.9,
                "concepts": 1,
                "answer_card_at_pct": 24,
                "ending": "cheat_sheet+series",
                "post_slot": "evening",
                "length_bucket": "40-45"
              },
              "beats": [{"key": "hook", "startSec": 0.0, "caption": "test"}],
              "criticPrediction": {"pass3s": 0.55, "saveRate": 0.03}
            }
            """;

    @BeforeEach
    void setUp() {
        manifestRepo = mock(ReelManifestRepository.class);
        reelRepo     = mock(IgReelRepository.class);
        genomeRepo   = mock(ReelGenomeRepository.class);
        when(manifestRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(genomeRepo.findByReelId(any())).thenReturn(Optional.empty());
        when(genomeRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(reelRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        service = new ManifestService(manifestRepo, reelRepo, genomeRepo, new ObjectMapper());
    }

    @Test
    void parseManifest_allTopLevelFieldsExtracted() throws Exception {
        IgAccount acc = new IgAccount();
        ReelManifest m = service.importOne(acc, SAMPLE_MANIFEST.getBytes());

        assertThat(m.getTitle()).isEqualTo("TechKahani 10 Load Balancer");
        assertThat(m.getTopic()).isEqualTo("load balancer");
        assertThat(m.getDurationSec()).isEqualTo(41.2);
        assertThat(m.getCoverKind()).isEqualTo("cheat_sheet");
        assertThat(m.getCtaKeyword()).isEqualTo("LB");
        assertThat(m.getSeriesName()).isEqualTo("System Design");
        assertThat(m.getSeriesPart()).isEqualTo(3);
        assertThat(m.getGenesJson()).contains("diagram_build");
    }

    @Test
    void autoMatch_byDuration_singleCandidate() {
        ReelManifest m = new ReelManifest();
        m.setDurationSec(41.2);
        m.setTopic("xyz_no_match");

        IgReel close = reel("some caption", 41.5);  // within 1s
        IgReel far   = reel("some caption", 70.0);

        assertThat(service.autoMatch(m, List.of(close, far))).contains(close);
    }

    @Test
    void autoMatch_byCaption_topicWordPresent() {
        ReelManifest m = new ReelManifest();
        m.setTopic("load balancer");

        IgReel matching    = reel("How load balancers work in AWS", null);
        IgReel nonMatching = reel("Docker containers explained", null);

        assertThat(service.autoMatch(m, List.of(matching, nonMatching))).contains(matching);
    }

    @Test
    void autoMatch_ambiguous_returnsEmpty() {
        ReelManifest m = new ReelManifest();
        m.setTopic("load balancer");

        IgReel r1 = reel("load balancer deep dive", null);
        IgReel r2 = reel("load balancer vs cdn", null);

        assertThat(service.autoMatch(m, List.of(r1, r2))).isEmpty();
    }

    @Test
    void autoMatch_durationIntersection_wins() {
        ReelManifest m = new ReelManifest();
        m.setDurationSec(41.2);
        m.setTopic("load balancer");

        IgReel captionOnly   = reel("load balancer", 70.0);  // caption ✓, duration ✗
        IgReel both          = reel("load balancer work", 41.5); // caption ✓, duration ✓

        assertThat(service.autoMatch(m, List.of(captionOnly, both))).contains(both);
    }

    @Test
    void applyGenome_fillsGenesFromManifest() throws Exception {
        IgReel reel = reel("load balancer", 41.0);
        reel.setPostedAt(eveningIst());

        ReelManifest m = new ReelManifest();
        m.setGenesJson(new ObjectMapper().readTree(SAMPLE_MANIFEST).path("genes").toString());
        m.setCoverKind("cheat_sheet");

        service.applyGenome(reel, m);

        // Genome should have been saved — capture it
        ReelGenome saved = genomeCaptor();
        assertThat(saved.getHookType()).isEqualTo("interview_question");
        assertThat(saved.getFormat()).isEqualTo("diagram_build");
        assertThat(saved.getFirstFrameDensity()).isEqualTo("text+visual");
        assertThat(saved.getVoicePaceWps()).isEqualTo(2.9);
        assertThat(saved.getConceptsPerReel()).isEqualTo(1);
        assertThat(saved.getAnswerCardAtPct()).isEqualTo(24);
        assertThat(saved.getEnding()).isEqualTo("cheat_sheet+series");
        assertThat(saved.getLengthBucket()).isEqualTo("36-50s"); // "40-45" → "36-50s"
        assertThat(saved.getCoverFrame()).isEqualTo("end");     // cheat_sheet → end
    }

    @Test
    void applyGenome_manualGene_notOverwritten() throws Exception {
        IgReel reel = reel("caption", 41.0);
        reel.setPostedAt(eveningIst());

        // Pre-existing genome with hookType = "conflict_first" set manually
        ReelGenome existing = new ReelGenome();
        existing.setReel(reel);
        existing.setHookType("conflict_first");
        existing.setGeneSources("{\"hookType\":\"manual\"}");
        when(genomeRepo.findByReelId(any())).thenReturn(Optional.of(existing));

        ReelManifest m = new ReelManifest();
        m.setGenesJson(new ObjectMapper().readTree(SAMPLE_MANIFEST).path("genes").toString());

        service.applyGenome(reel, m);

        ReelGenome saved = genomeCaptor();
        assertThat(saved.getHookType()).isEqualTo("conflict_first"); // not overwritten
    }

    @Test
    void postSlot_derivedFromIstHour() {
        assertThat(ManifestService.postSlot(6)).isEqualTo("morning");
        assertThat(ManifestService.postSlot(12)).isEqualTo("afternoon");
        assertThat(ManifestService.postSlot(17)).isEqualTo("evening");
        assertThat(ManifestService.postSlot(22)).isEqualTo("night");
        assertThat(ManifestService.postSlot(2)).isEqualTo("night");
    }

    @Test
    void coverKindToFrame_mapping() {
        assertThat(ManifestService.coverKindToFrame("hook")).isEqualTo("hook");
        assertThat(ManifestService.coverKindToFrame("cheat_sheet")).isEqualTo("end");
        assertThat(ManifestService.coverKindToFrame("end")).isEqualTo("end");
        assertThat(ManifestService.coverKindToFrame("mid")).isEqualTo("mid");
        assertThat(ManifestService.coverKindToFrame(null)).isNull();
    }

    @Test
    void normaliseLengthBucket_manifestToGenomeFormat() {
        assertThat(ManifestService.normaliseLengthBucket("40-45")).isEqualTo("36-50s");
        assertThat(ManifestService.normaliseLengthBucket("20-25")).isEqualTo("21-35s");
        assertThat(ManifestService.normaliseLengthBucket("10-15")).isEqualTo("<=20s");
        assertThat(ManifestService.normaliseLengthBucket("80-90")).isEqualTo(">75s");
        assertThat(ManifestService.normaliseLengthBucket(null)).isNull();
    }

    // ── helpers ───────────────────────────────────────────────────────────

    private static IgReel reel(String caption, Double durationSec) {
        IgReel r = new IgReel();
        r.setId((long) (Math.random() * 1_000_000));
        r.setMediaId("m" + r.getId());
        r.setCaption(caption);
        r.setDurationSec(durationSec);
        r.setPostedAt(Instant.now());
        IgAccount acc = new IgAccount();
        r.setAccount(acc);
        return r;
    }

    private static Instant eveningIst() {
        return ZonedDateTime.now(ZoneId.of("Asia/Kolkata"))
                .withHour(19).toInstant();
    }

    private ReelGenome genomeCaptor() {
        var captor = org.mockito.ArgumentCaptor.forClass(ReelGenome.class);
        verify(genomeRepo).save(captor.capture());
        return captor.getValue();
    }
}
