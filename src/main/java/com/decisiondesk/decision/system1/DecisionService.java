package com.decisiondesk.decision.system1;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.decisiondesk.config.DecisionDeskProperties;
import com.decisiondesk.decision.DecisionResult;
import com.decisiondesk.decision.DecisionResult.Status;
import com.decisiondesk.decision.plan.QuestionPlan;
import com.decisiondesk.decision.plan.QuestionPlan.PlannedDecision;
import com.decisiondesk.knowledge.application.RetrievalService;
import com.decisiondesk.knowledge.infrastructure.ChunkSearchRepository.ChunkHit;

/**
 * Steps 3-4 (docs/05): per decision, retrieve its own policy clause (tenant-filtered), build a compact state, then
 * decide with the rule adapter (numeric comparisons) or System 1. Decisions run in parallel on virtual threads.
 * Thresholds: BOOLEAN P(YES) ≥ 0.70 → TRUE, ≤ 0.30 → FALSE; CHOICE top ≥ 0.70 and ahead by ≥ 0.10; else UNCERTAIN.
 */
@Service
public class DecisionService {

    private static final Logger log = LoggerFactory.getLogger(DecisionService.class);
    private static final Map<String, String> YES_NO = yesNo();
    private static final long DECISION_TIMEOUT_SECONDS = 120;
    private static final Set<String> STOP_WORDS = Set.of("the", "a", "an", "of", "to", "and", "or", "is", "are",
            "does", "do", "for", "in", "on", "with", "what", "how", "student", "students", "applicant", "policy",
            "meet", "meets", "requirement", "that", "this", "their", "s");

    private final RetrievalService retrieval;
    private final SystemOneClient systemOne;
    private final RuleAdapter rules;
    private final DecisionDeskProperties.System1 thresholds;
    private final DecisionDeskProperties.Decision config;

    public DecisionService(RetrievalService retrieval, SystemOneClient systemOne, RuleAdapter rules,
            DecisionDeskProperties properties) {
        this.retrieval = retrieval;
        this.systemOne = systemOne;
        this.rules = rules;
        this.thresholds = properties.system1();
        this.config = properties.decision();
    }

    /** One result per planned decision, in plan order. Never throws for a single failed decision. */
    public List<DecisionResult> decide(UUID organizationId, QuestionPlan plan) {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<CompletableFuture<DecisionResult>> futures = plan.decisions().stream()
                    .map(d -> CompletableFuture.supplyAsync(() -> decideOne(organizationId, plan, d), executor)
                            .orTimeout(DECISION_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            .exceptionally(ex -> failed(d, ex)))
                    .toList();
            return futures.stream().map(CompletableFuture::join).toList();
        }
    }

    private DecisionResult decideOne(UUID organizationId, QuestionPlan plan, PlannedDecision d) {
        String type = d.type().toUpperCase(Locale.ROOT);
        String query = plan.searchQueries().get(d.query());
        List<ChunkHit> chunks = retrieval.retrieve(organizationId, query).chunks();
        List<ChunkHit> sources = chunks.subList(0, Math.min(config.chunksPerDecision(), chunks.size()));
        if (sources.isEmpty()) {
            // Never decided from general knowledge.
            return DecisionResult.notDecided(d.key(), type, Status.NO_POLICY, "no policy text found", sources);
        }

        List<String> needed = d.facts() == null ? List.of() : d.facts();
        List<String> missing = needed.stream().filter(f -> factValue(plan.facts(), f) == null).toList();
        if (!missing.isEmpty()) {
            return DecisionResult.notDecided(d.key(), type, Status.MISSING_FACT, String.join(", ", missing),
                    sources);
        }

        String policy = compactPolicy(sources, d.instructions() + " " + query);
        if (type.equals("BOOLEAN") && needed.size() == 1) {
            String fact = needed.getFirst();
            Optional<Boolean> ruled = rules.compare(fact, factValue(plan.facts(), fact), policy);
            if (ruled.isPresent()) {
                return new DecisionResult(d.key(), type, Status.DECIDED, ruled.get() ? "TRUE" : "FALSE", 1.0,
                        "rule", null, sources);
            }
        }

        Map<String, Object> applicant = new LinkedHashMap<>();
        needed.forEach(f -> applicant.put(f, factValue(plan.facts(), f)));
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("policy", policy);
        state.put("applicant", applicant);

        Map<String, String> options = type.equals("BOOLEAN") ? YES_NO : d.options();
        Map<String, Double> distribution;
        try {
            distribution = systemOne.choose(d.key(), d.instructions(), options, state);
        } catch (SystemOneClient.SystemOneException ex) {
            log.warn("System 1 unavailable: key={}, error={}", d.key(), ex.getMessage());
            // Keep the sources: the visitor still gets the relevant policy text with citations.
            return DecisionResult.notDecided(d.key(), type, Status.FAILED, "decision model unavailable", sources);
        }
        return threshold(d.key(), type, distribution, sources);
    }

    private DecisionResult threshold(String key, String type, Map<String, Double> distribution,
            List<ChunkHit> sources) {
        double decided = thresholds.decidedThreshold();
        if (type.equals("BOOLEAN")) {
            double yes = distribution.getOrDefault("YES", 0.0);
            if (yes >= decided) {
                return new DecisionResult(key, type, Status.DECIDED, "TRUE", yes, "system1", null, sources);
            }
            if (yes <= 1 - decided) {
                return new DecisionResult(key, type, Status.DECIDED, "FALSE", 1 - yes, "system1", null, sources);
            }
            return new DecisionResult(key, type, Status.UNCERTAIN, null, Math.max(yes, 1 - yes), "system1",
                    "P(YES)=" + round(yes), sources);
        }
        List<Map.Entry<String, Double>> ranked = distribution.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue(Comparator.reverseOrder())).toList();
        Map.Entry<String, Double> top = ranked.getFirst();
        double second = ranked.size() > 1 ? ranked.get(1).getValue() : 0.0;
        if (top.getValue() >= decided && top.getValue() - second >= thresholds.choiceMargin()) {
            return new DecisionResult(key, type, Status.DECIDED, top.getKey(), top.getValue(), "system1", null,
                    sources);
        }
        return new DecisionResult(key, type, Status.UNCERTAIN, null, top.getValue(), "system1",
                ranked.stream().map(e -> e.getKey() + "=" + round(e.getValue())).collect(Collectors.joining(", ")),
                sources);
    }

    private DecisionResult failed(PlannedDecision d, Throwable ex) {
        Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
        log.warn("Decision failed: key={}, error={}", d.key(), cause.toString());
        return DecisionResult.notDecided(d.key(), d.type().toUpperCase(Locale.ROOT), Status.FAILED,
                cause instanceof SystemOneClient.SystemOneException ? "decision model unavailable" : "error",
                List.of());
    }

    /**
     * Laya's window is small (512 tokens), so each decision gets only the best 1-3 sentences of its clauses,
     * ranked by word overlap with the decision's instructions and query, kept in document order.
     */
    String compactPolicy(List<ChunkHit> sources, String focus) {
        Set<String> focusWords = words(focus);
        List<String> sentences = new ArrayList<>();
        for (ChunkHit chunk : sources) {
            sentences.addAll(Arrays.asList(chunk.content().replaceAll("\\s+", " ").split("(?<=[.!?;])\\s+")));
        }
        List<Integer> best = new ArrayList<>();
        for (int i = 0; i < sentences.size(); i++) {
            best.add(i);
        }
        best.sort(Comparator.comparingInt((Integer i) -> overlap(words(sentences.get(i)), focusWords)).reversed());
        List<Integer> chosen = best.subList(0, Math.min(3, best.size())).stream().sorted().toList();

        StringBuilder sb = new StringBuilder();
        for (int i : chosen) {
            String s = sentences.get(i).strip();
            if (sb.length() + s.length() + 1 > config.policyStateChars()) {
                break;
            }
            sb.append(sb.isEmpty() ? "" : " ").append(s);
        }
        if (sb.isEmpty() && !sentences.isEmpty()) {
            String first = sentences.get(chosen.isEmpty() ? 0 : chosen.getFirst()).strip();
            sb.append(first, 0, Math.min(first.length(), config.policyStateChars()));
        }
        return sb.toString();
    }

    private static Set<String> words(String text) {
        return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}.]+"))
                .map(w -> w.replaceAll("^\\.+|\\.+$", ""))
                .filter(w -> !w.isEmpty() && !STOP_WORDS.contains(w))
                .collect(Collectors.toSet());
    }

    private static int overlap(Set<String> a, Set<String> b) {
        int n = 0;
        for (String w : a) {
            if (b.contains(w)) {
                n++;
            }
        }
        return n;
    }

    private static String round(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    /** The LLM plan's decisions can name a fact with different casing than the top-level facts map (e.g. "gPA" vs
     * "gpa"); matching case-insensitively avoids a false MISSING_FACT for a value the visitor actually gave. */
    private static Object factValue(Map<String, Object> facts, String name) {
        Object direct = facts.get(name);
        if (direct != null) {
            return direct;
        }
        for (Map.Entry<String, Object> e : facts.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    private static Map<String, String> yesNo() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("YES", "yes, the condition is met");
        m.put("NO", "no, the condition is not met");
        return m;
    }
}
