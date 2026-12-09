package com.creatorcoach.feedback;

import com.creatorcoach.feedback.domain.FeedbackRule;
import com.creatorcoach.feedback.repo.FeedbackRuleRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.List;
import java.util.Map;

/**
 * Loads rulebook.yaml at startup and upserts each rule into feedback_rule.
 *
 * Upsert policy:
 *  - id/stage/ruleType/statement/checkExpr/fixJson/createdFromReel are always overwritten
 *    (so spec changes in the YAML are reflected without a migration).
 *  - support/againstCount/confidence/status are NEVER touched once set
 *    (evidence accumulates across restarts).
 *  - New rules are inserted with defaults: support=0, against=0, confidence=0.33, status=hypothesis.
 */
@Component
public class RulebookLoader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RulebookLoader.class);

    private final FeedbackRuleRepository rules;
    private final ObjectMapper json;

    public RulebookLoader(FeedbackRuleRepository rules, ObjectMapper json) {
        this.rules = rules;
        this.json = json;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws Exception {
        List<Map<String, Object>> ruleList = loadYaml();
        int inserted = 0, updated = 0;
        for (Map<String, Object> entry : ruleList) {
            String id = (String) entry.get("id");
            if (id == null) continue;

            FeedbackRule rule = rules.findById(id).orElseGet(() -> {
                FeedbackRule r = new FeedbackRule();
                r.setId(id);
                return r;
            });

            boolean isNew = rule.getSupport() == 0 && rule.getAgainstCount() == 0
                    && "hypothesis".equals(rule.getStatus());

            // Always update the spec fields
            rule.setStage((String) entry.get("stage"));
            rule.setRuleType((String) entry.get("type"));
            rule.setStatement(trimStatement((String) entry.get("statement")));
            rule.setCheckExpr(trimStatement((String) entry.get("checkExpr")));
            rule.setFixJson(serializeFix(entry.get("fix")));
            rule.setCreatedFromReel((String) entry.get("createdFromReel"));

            // Bayesian prior fields (v2) — always overwrite from YAML
            if (entry.containsKey("gene"))            rule.setGene((String) entry.get("gene"));
            if (entry.containsKey("compliantValues")) rule.setCompliantValues(serializeFix(entry.get("compliantValues")));
            if (entry.containsKey("targetMetric"))    rule.setTargetMetric((String) entry.get("targetMetric"));
            if (entry.containsKey("priorMean"))       rule.setPriorMean(toDouble(entry.get("priorMean")));
            if (entry.containsKey("priorStrength"))   rule.setPriorStrength(toInt(entry.get("priorStrength")));
            if (entry.containsKey("hard"))            rule.setHard(Boolean.TRUE.equals(entry.get("hard")));

            rules.save(rule);
            if (isNew && rule.getSupport() == 0) inserted++; else updated++;
        }
        log.info("Rulebook loaded: {} inserted, {} updated ({} total)",
                inserted, updated, ruleList.size());
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadYaml() throws Exception {
        Yaml yaml = new Yaml();
        try (InputStream in = new ClassPathResource("rulebook.yaml").getInputStream()) {
            Map<String, Object> doc = yaml.load(in);
            return (List<Map<String, Object>>) doc.get("rules");
        }
    }

    private String trimStatement(String s) {
        return s == null ? "" : s.strip().replaceAll("\\s+", " ");
    }

    private String serializeFix(Object fix) throws Exception {
        if (fix == null) return null;
        return json.writeValueAsString(fix);
    }

    private double toDouble(Object v) {
        if (v instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(String.valueOf(v)); } catch (Exception e) { return 0.65; }
    }

    private int toInt(Object v) {
        if (v instanceof Number n) return n.intValue();
        try { return Integer.parseInt(String.valueOf(v)); } catch (Exception e) { return 3; }
    }
}
