package com.decisiondesk.decision;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.decisiondesk.assistant.application.AnswerGenerator;
import com.decisiondesk.assistant.application.AnswerGenerator.GeneratedAnswer;
import com.decisiondesk.assistant.domain.AnswerOutcome;
import com.decisiondesk.assistant.infrastructure.QuestionLogRepository.Citation;
import com.decisiondesk.config.DecisionDeskProperties;
import com.decisiondesk.decision.DecisionResult.Status;
import com.decisiondesk.decision.combine.CombinationEngine;
import com.decisiondesk.decision.combine.CombinationEngine.Combined;
import com.decisiondesk.decision.combine.CombinationEngine.Tri;
import com.decisiondesk.decision.combine.Expr;
import com.decisiondesk.decision.plan.QuestionPlan;
import com.decisiondesk.decision.plan.QuestionPlan.PlannedDecision;
import com.decisiondesk.decision.plan.QuestionPlanner;
import com.decisiondesk.decision.plan.QuestionPlanner.ValidPlan;
import com.decisiondesk.decision.system1.DecisionService;
import com.decisiondesk.knowledge.infrastructure.ChunkSearchRepository.ChunkHit;

/**
 * The LLM plans, System 1 decides, Java combines, the LLM explains (docs/05-ai-decision-pipeline.md).
 * Returns empty when the question is not a decision question or the plan is invalid twice: the caller then answers
 * with the plain RAG path. The verdict is fixed before the explain call; an answer that contradicts it is regenerated
 * once, then sent for review.
 */
@Service
public class DecisionPipeline {

    private static final Logger log = LoggerFactory.getLogger(DecisionPipeline.class);
    private static final Pattern SAYS_ELIGIBLE = Pattern.compile(
            "(?i)\\byou (?:are|would be|will be|'re) (?:eligible|qualified)\\b|\\byou (?:qualify|can apply|meet all)\\b");
    private static final Pattern SAYS_NOT_ELIGIBLE = Pattern.compile(
            "(?i)\\bnot eligible\\b|\\bineligible\\b|\\b(?:do|does|would) not qualify\\b|\\bdon't qualify\\b|\\bcannot apply\\b");

    public enum Verdict {
        ELIGIBLE, NOT_ELIGIBLE, CATEGORY, INSUFFICIENT_INFORMATION, NO_POLICY_FOUND, NEEDS_REVIEW, UNAVAILABLE
    }

    private final QuestionPlanner planner;
    private final DecisionService decisions;
    private final CombinationEngine combiner;
    private final AnswerGenerator generator;
    private final boolean enabled;

    public DecisionPipeline(QuestionPlanner planner, DecisionService decisions, CombinationEngine combiner,
            AnswerGenerator generator, DecisionDeskProperties properties) {
        this.planner = planner;
        this.decisions = decisions;
        this.combiner = combiner;
        this.generator = generator;
        this.enabled = properties.decision().enabled();
    }

    public boolean enabled() {
        return enabled;
    }

    /**
     * @param notFoundReply the assistant's "not in the knowledge base" text
     * @return the answer, or empty to use the RAG path (plan carries the question type for the trace)
     * @throws RuntimeException when the LLM cannot be reached (the caller reports LLM_UNAVAILABLE)
     */
    public Optional<PipelineAnswer> answer(UUID organizationId, String question, String notFoundReply) {
        Map<String, Long> stageMs = new LinkedHashMap<>();
        long t = System.nanoTime();
        Optional<ValidPlan> planned = planner.plan(question);
        stageMs.put("understand", elapsed(t));
        if (planned.isEmpty() || !planned.get().plan().needsDecisions()) {
            log.info("Decision pipeline: RAG path, questionType={}",
                    planned.map(p -> p.plan().questionType()).orElse("INVALID_PLAN"));
            return Optional.empty();
        }
        QuestionPlan plan = planned.get().plan();
        Expr combine = planned.get().combine();

        t = System.nanoTime();
        List<DecisionResult> results = decisions.decide(organizationId, plan);
        stageMs.put("retrieveAndDecide", elapsed(t));
        Map<String, DecisionResult> byKey = new LinkedHashMap<>();
        results.forEach(r -> byKey.put(r.key(), r));

        Combined combined = combiner.evaluate(combine, byKey);
        Verdict verdict = verdict(combine, combined, byKey);
        List<DecisionResult> because = combined.because().stream().map(byKey::get).toList();
        List<ChunkHit> sources = sources(results);

        t = System.nanoTime();
        PipelineAnswer answer = switch (verdict) {
            case ELIGIBLE, NOT_ELIGIBLE, CATEGORY, INSUFFICIENT_INFORMATION ->
                    explain(question, plan, verdict, because, sources);
            case NO_POLICY_FOUND -> fixed(notFoundReply, AnswerOutcome.UNANSWERED, List.of());
            case NEEDS_REVIEW -> fixed("I found the relevant policy, but I couldn't decide this with enough "
                    + "confidence. Please check the referenced pages or contact the organization.",
                    AnswerOutcome.NEEDS_REVIEW, sources);
            case UNAVAILABLE -> fixed("I can't evaluate this right now. The referenced pages contain the relevant "
                    + "policy; please check them or try again later.", AnswerOutcome.NEEDS_REVIEW, sources);
        };
        stageMs.put("explain", elapsed(t));

        DecisionTrace trace = new DecisionTrace("decision", plan.questionType(), plan.facts(), steps(plan, results),
                plan.combine(), verdict.name(), because.stream().map(DecisionPipeline::reason).toList(), stageMs);
        log.info("Decision pipeline: verdict={}, decisions={}, outcome={}", verdict,
                results.stream().map(r -> r.key() + ":" + r.status()).toList(), answer.outcome());
        return Optional.of(new PipelineAnswer(answer.answer(), answer.outcome(), answer.references(), trace,
                bestSimilarity(results)));
    }

    /** Verdict mapping (docs/05 §5). For UNKNOWN the deciding inputs' worst status wins. */
    static Verdict verdict(Expr combine, Combined combined, Map<String, DecisionResult> byKey) {
        boolean singleChoice = combine instanceof Expr.Ref ref && byKey.get(ref.key()) != null
                && "CHOICE".equals(byKey.get(ref.key()).type());
        Set<Status> statuses = new LinkedHashSet<>();
        combined.because().forEach(k -> statuses.add(byKey.get(k) == null ? Status.FAILED : byKey.get(k).status()));
        if (singleChoice && statuses.equals(Set.of(Status.DECIDED))) {
            return Verdict.CATEGORY;
        }
        if (!singleChoice && combined.value() == Tri.TRUE) {
            return Verdict.ELIGIBLE;
        }
        if (!singleChoice && combined.value() == Tri.FALSE) {
            return Verdict.NOT_ELIGIBLE;
        }
        if (statuses.contains(Status.FAILED)) {
            return Verdict.UNAVAILABLE;
        }
        if (statuses.contains(Status.UNCERTAIN)) {
            return Verdict.NEEDS_REVIEW;
        }
        if (statuses.contains(Status.MISSING_FACT)) {
            return Verdict.INSUFFICIENT_INFORMATION;
        }
        return Verdict.NO_POLICY_FOUND;
    }

    private PipelineAnswer explain(String question, QuestionPlan plan, Verdict verdict, List<DecisionResult> because,
            List<ChunkHit> sources) {
        if (sources.isEmpty()) {
            return fixed("I couldn't find the policy needed to answer this.", AnswerOutcome.UNANSWERED, List.of());
        }
        String decision = decisionBlock(plan, verdict, because);
        for (int attempt = 1; attempt <= 2; attempt++) {
            GeneratedAnswer generated = generator.explain(question, sources, decision);
            if (!generated.answerable() || generated.answer().isBlank() || generated.citedSources().isEmpty()) {
                break;
            }
            if (contradicts(verdict, generated.answer())) {
                log.info("Explanation contradicts verdict {} (attempt {})", verdict, attempt);
                continue;
            }
            List<ChunkHit> cited = generated.citedSources().stream().map(sources::get).toList();
            return new PipelineAnswer(generated.answer(), AnswerOutcome.ANSWERED, citations(cited), null, null);
        }
        return fixed("I found the relevant policy, but I couldn't confirm an exact answer. Please check the "
                + "referenced pages or contact the organization.", AnswerOutcome.NEEDS_REVIEW,
                sources.subList(0, Math.min(2, sources.size())));
    }

    static boolean contradicts(Verdict verdict, String answer) {
        return switch (verdict) {
            case NOT_ELIGIBLE -> SAYS_ELIGIBLE.matcher(answer).find() && !SAYS_NOT_ELIGIBLE.matcher(answer).find();
            case ELIGIBLE -> SAYS_NOT_ELIGIBLE.matcher(answer).find();
            default -> false;
        };
    }

    /** The fixed facts the explain call must state (no probabilities: the visitor needs the result and why). */
    private static String decisionBlock(QuestionPlan plan, Verdict verdict, List<DecisionResult> because) {
        StringBuilder sb = new StringBuilder();
        switch (verdict) {
            case ELIGIBLE -> sb.append("Result: ELIGIBLE. All conditions are met.\n");
            case NOT_ELIGIBLE -> sb.append("Result: NOT ELIGIBLE. These conditions are not met:\n");
            case CATEGORY -> sb.append("Result: the policy option that applies is shown below.\n");
            default -> sb.append("Result: CANNOT DECIDE YET. Information the visitor did not give: ")
                    .append(String.join(", ", missingFacts(because))).append(". Ask the visitor for it.\n");
        }
        Map<String, PlannedDecision> planned = new LinkedHashMap<>();
        plan.decisions().forEach(d -> planned.put(d.key(), d));
        for (DecisionResult r : because) {
            PlannedDecision d = planned.get(r.key());
            if (r.status() != Status.DECIDED || d == null) {
                continue;
            }
            String value = "CHOICE".equals(r.type())
                    ? r.value() + " (" + d.options().getOrDefault(r.value(), "") + ")"
                    : "TRUE".equals(r.value()) ? "yes" : "no";
            sb.append("- ").append(d.instructions()).append(" -> ").append(value).append('\n');
        }
        if (!plan.facts().isEmpty()) {
            sb.append("Facts the visitor stated: ").append(plan.facts()).append('\n');
        }
        return sb.toString().strip();
    }

    private static List<String> missingFacts(List<DecisionResult> because) {
        Set<String> missing = new LinkedHashSet<>();
        because.stream().filter(r -> r.status() == Status.MISSING_FACT && r.detail() != null)
                .forEach(r -> missing.addAll(List.of(r.detail().split(",\\s*"))));
        return new ArrayList<>(missing);
    }

    private static String reason(DecisionResult r) {
        return r.key() + ": " + r.status() + (r.value() == null ? "" : " " + r.value())
                + (r.detail() == null ? "" : " (" + r.detail() + ")");
    }

    private static List<ChunkHit> sources(List<DecisionResult> results) {
        Map<Object, ChunkHit> unique = new LinkedHashMap<>();
        results.forEach(r -> r.sources().forEach(c -> unique.putIfAbsent(c.chunkId(), c)));
        return new ArrayList<>(unique.values());
    }

    private static List<DecisionTrace.Step> steps(QuestionPlan plan, List<DecisionResult> results) {
        Map<String, String> instructions = new LinkedHashMap<>();
        plan.decisions().forEach(d -> instructions.put(d.key(), d.instructions()));
        return results.stream().map(r -> new DecisionTrace.Step(r.key(), r.type(), instructions.get(r.key()),
                r.status().name(), r.value(), Math.round(r.confidence() * 1000) / 1000.0, r.adapter(), r.detail(),
                r.sources().stream().map(c -> c.filename() + " p." + c.pageNumber()).toList())).toList();
    }

    private static PipelineAnswer fixed(String text, AnswerOutcome outcome, List<ChunkHit> sources) {
        return new PipelineAnswer(text, outcome, citations(sources), null, null);
    }

    private static List<Citation> citations(List<ChunkHit> chunks) {
        Set<Citation> unique = new LinkedHashSet<>();
        chunks.forEach(c -> unique.add(new Citation(c.filename(), c.pageNumber())));
        return new ArrayList<>(unique);
    }

    private static Double bestSimilarity(List<DecisionResult> results) {
        return results.stream().flatMap(r -> r.sources().stream()).map(ChunkHit::similarity)
                .max(Double::compare).orElse(null);
    }

    private static long elapsed(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    public record PipelineAnswer(String answer, AnswerOutcome outcome, List<Citation> references,
            DecisionTrace trace, Double bestSimilarity) {
    }
}
