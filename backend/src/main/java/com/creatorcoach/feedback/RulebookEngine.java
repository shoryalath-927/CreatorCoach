package com.creatorcoach.feedback;

import com.creatorcoach.domain.IgAccount;
import com.creatorcoach.feedback.domain.FeedbackRule;
import com.creatorcoach.feedback.domain.ReelGenome;
import com.creatorcoach.feedback.repo.FeedbackRuleRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.expression.EvaluationException;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.ParseException;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.SimpleEvaluationContext;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Evaluates every active rule against a reel's genome and funnel metrics using SpEL.
 *
 * Sandbox: SimpleEvaluationContext — property getters only, no type references,
 * no static calls, no assignment.  Expressions see three root-level properties:
 * genome, metrics, account.
 */
@Service
public class RulebookEngine {

    private static final Logger log = LoggerFactory.getLogger(RulebookEngine.class);

    public record Finding(
            String ruleId,
            String severity,     // high (hard rule) | medium (soft)
            String statement,
            String fix,          // fixJson from the rule, or null
            List<String> evidence
    ) {}

    /** Root object exposed to SpEL. All three fields are accessible as top-level properties. */
    public record EvalRoot(ReelGenome genome, FunnelMetrics metrics, IgAccount account) {}

    private final FeedbackRuleRepository rules;
    private final ExpressionParser parser = new SpelExpressionParser();

    public RulebookEngine(FeedbackRuleRepository rules) {
        this.rules = rules;
    }

    /**
     * Returns one Finding per rule that is violated. Process rules always pass silently.
     * Null genome is allowed — rules that reference genome fields will be skipped (not violated).
     */
    public List<Finding> evaluate(ReelGenome genome, FunnelMetrics metrics, IgAccount account) {
        List<Finding> findings = new ArrayList<>();
        EvalRoot root = new EvalRoot(genome != null ? genome : emptyGenome(), metrics, account);
        SimpleEvaluationContext ctx = SimpleEvaluationContext.forReadOnlyDataBinding()
                .withRootObject(root).build();

        for (FeedbackRule rule : rules.findByStatus("hypothesis")) {
            if ("process".equals(rule.getRuleType())) continue;
            evaluateRule(rule, ctx, findings);
        }
        for (FeedbackRule rule : rules.findByStatus("confirmed")) {
            if ("process".equals(rule.getRuleType())) continue;
            evaluateRule(rule, ctx, findings);
        }
        return findings;
    }

    private void evaluateRule(FeedbackRule rule, SimpleEvaluationContext ctx, List<Finding> out) {
        try {
            Expression expr = parser.parseExpression(rule.getCheckExpr());
            Boolean passes = expr.getValue(ctx, Boolean.class);
            if (Boolean.FALSE.equals(passes)) {
                String severity = "hard".equals(rule.getRuleType()) ? "high" : "medium";
                out.add(new Finding(rule.getId(), severity, rule.getStatement(),
                        rule.getFixJson(), buildEvidence(rule, ctx)));
            }
        } catch (ParseException | EvaluationException e) {
            // Missing genome field or bad expression — skip silently, log at debug
            log.debug("Rule {} skipped ({}): {}", rule.getId(), e.getClass().getSimpleName(), e.getMessage());
        }
    }

    private List<String> buildEvidence(FeedbackRule rule, SimpleEvaluationContext ctx) {
        List<String> ev = new ArrayList<>();
        String expr = rule.getCheckExpr();
        try {
            if (expr.contains("skipRate")) {
                Object v = parser.parseExpression("metrics.skipRate").getValue(ctx);
                if (v != null) ev.add(String.format("skip %.0f%%", ((Number) v).doubleValue()));
            }
            if (expr.contains("completion")) {
                Object v = parser.parseExpression("metrics.completion").getValue(ctx);
                if (v != null) ev.add(String.format("completion %.0f%%", ((Number) v).doubleValue() * 100));
            }
            if (expr.contains("payoffPosition")) {
                Object v = parser.parseExpression("genome.payoffPosition").getValue(ctx);
                if (v != null) ev.add(String.format("payoff at %.0f%%", ((Number) v).doubleValue() * 100));
            }
            if (expr.contains("firstFrameDensity")) {
                Object v = parser.parseExpression("genome.firstFrameDensity").getValue(ctx);
                if (v != null) ev.add("frame 1: " + v);
            }
            if (expr.contains("coverFrame")) {
                Object v = parser.parseExpression("genome.coverFrame").getValue(ctx);
                if (v != null) ev.add("cover: " + v);
            }
            if (expr.contains("lengthSec")) {
                Object v = parser.parseExpression("genome.lengthSec").getValue(ctx);
                if (v != null) ev.add(String.format("%.0f s", ((Number) v).doubleValue()));
            }
            if (expr.contains("hookType")) {
                Object v = parser.parseExpression("genome.hookType").getValue(ctx);
                if (v != null) ev.add("hook: " + v);
            }
            if (expr.contains("setupShare")) {
                Object v = parser.parseExpression("genome.setupShare").getValue(ctx);
                if (v != null) ev.add(String.format("setup %.0f%%", ((Number) v).doubleValue() * 100));
            }
            if (expr.contains("conceptsPerReel")) {
                Object v = parser.parseExpression("genome.conceptsPerReel").getValue(ctx);
                if (v != null) ev.add(v + " concepts");
            }
            if (expr.contains("shareTrigger")) {
                Object v = parser.parseExpression("genome.shareTrigger").getValue(ctx);
                if (v != null) ev.add("trigger: " + v);
            }
            if (expr.contains("voicePaceWps")) {
                Object v = parser.parseExpression("genome.voicePaceWps").getValue(ctx);
                if (v != null) ev.add(String.format("%.1f wps", ((Number) v).doubleValue()));
            }
        } catch (Exception ignored) {}
        return ev;
    }

    private ReelGenome emptyGenome() {
        return new ReelGenome(); // all null — SpEL access will throw EvaluationException, caught above
    }
}
