package com.creatorcoach.web;

import com.creatorcoach.domain.IgReel;
import com.creatorcoach.feedback.domain.ReelGenome;
import com.creatorcoach.feedback.repo.ReelGenomeRepository;
import com.creatorcoach.repo.IgReelRepository;
import com.creatorcoach.service.NotFoundException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.ZoneId;
import java.time.ZonedDateTime;

@RestController
@RequestMapping("/api/reels/{reelId}/genome")
public class GenomeController {

    public record GenomeRequest(
            String hookType, String firstFrameDensity,
            Double lengthSec, String lengthBucket,
            Double setupShare, Double payoffPosition, Double payoffSec,
            Integer conceptsPerReel, String analogy, String shareTrigger,
            Double voicePaceWps, Double maxHoldSec, String coverFrame,
            String topic, Boolean hasConcreteVisual, Boolean hasAnswerCard
    ) {}

    public record GenomeDto(
            Long reelId, String hookType, String firstFrameDensity,
            Double lengthSec, String lengthBucket,
            Double setupShare, Double payoffPosition, Double payoffSec,
            Integer conceptsPerReel, String analogy, String shareTrigger,
            Double voicePaceWps, Double maxHoldSec, String coverFrame,
            Integer postHourIst, String weekday, String topic,
            Boolean hasConcreteVisual, Boolean hasAnswerCard
    ) {
        static GenomeDto of(ReelGenome g) {
            return new GenomeDto(g.getReel().getId(), g.getHookType(), g.getFirstFrameDensity(),
                    g.getLengthSec(), g.getLengthBucket(), g.getSetupShare(), g.getPayoffPosition(),
                    g.getPayoffSec(), g.getConceptsPerReel(), g.getAnalogy(), g.getShareTrigger(),
                    g.getVoicePaceWps(), g.getMaxHoldSec(), g.getCoverFrame(),
                    g.getPostHourIst(), g.getWeekday(), g.getTopic(),
                    g.getHasConcreteVisual(), g.getHasAnswerCard());
        }
    }

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final IgReelRepository reels;
    private final ReelGenomeRepository genomes;

    public GenomeController(IgReelRepository reels, ReelGenomeRepository genomes) {
        this.reels = reels;
        this.genomes = genomes;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public GenomeDto get(@PathVariable Long reelId) {
        return genomes.findByReelId(reelId)
                .map(GenomeDto::of)
                .orElseThrow(() -> new NotFoundException("No genome for this reel"));
    }

    @PutMapping
    @Transactional
    public GenomeDto set(@PathVariable Long reelId, @RequestBody GenomeRequest req) {
        IgReel reel = reels.findById(reelId).orElseThrow(() -> new NotFoundException("Reel not found"));
        ReelGenome g = genomes.findByReelId(reelId).orElseGet(() -> {
            ReelGenome n = new ReelGenome();
            n.setReel(reel);
            return n;
        });

        // User-supplied fields
        if (req.hookType() != null)          g.setHookType(req.hookType());
        if (req.firstFrameDensity() != null) g.setFirstFrameDensity(req.firstFrameDensity());
        if (req.setupShare() != null)        g.setSetupShare(req.setupShare());
        if (req.payoffPosition() != null)    g.setPayoffPosition(req.payoffPosition());
        if (req.payoffSec() != null)         g.setPayoffSec(req.payoffSec());
        if (req.conceptsPerReel() != null)   g.setConceptsPerReel(req.conceptsPerReel());
        if (req.analogy() != null)           g.setAnalogy(req.analogy());
        if (req.shareTrigger() != null)      g.setShareTrigger(req.shareTrigger());
        if (req.voicePaceWps() != null)      g.setVoicePaceWps(req.voicePaceWps());
        if (req.maxHoldSec() != null)        g.setMaxHoldSec(req.maxHoldSec());
        if (req.coverFrame() != null)        g.setCoverFrame(req.coverFrame());
        if (req.topic() != null)             g.setTopic(req.topic());
        if (req.hasConcreteVisual() != null) g.setHasConcreteVisual(req.hasConcreteVisual());
        if (req.hasAnswerCard() != null)     g.setHasAnswerCard(req.hasAnswerCard());

        // Auto-derive from reel metadata
        Double ls = req.lengthSec() != null ? req.lengthSec()
                : reel.getDurationSec() != null ? reel.getDurationSec().doubleValue() : null;
        if (ls != null) {
            g.setLengthSec(ls);
            g.setLengthBucket(req.lengthBucket() != null ? req.lengthBucket() : lengthBucket(ls));
        }
        if (reel.getPostedAt() != null) {
            ZonedDateTime zdt = reel.getPostedAt().atZone(IST);
            g.setPostHourIst(zdt.getHour());
            g.setWeekday(zdt.getDayOfWeek().name().substring(0, 3));
        }

        return GenomeDto.of(genomes.save(g));
    }

    private static String lengthBucket(double sec) {
        if (sec <= 20) return "<=20s";
        if (sec <= 35) return "21-35s";
        if (sec <= 50) return "36-50s";
        if (sec <= 75) return "51-75s";
        return ">75s";
    }
}
