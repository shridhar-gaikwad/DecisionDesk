package com.decisiondesk.decision.plan;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

import com.decisiondesk.config.DecisionDeskProperties;
import com.decisiondesk.decision.combine.Expr;
import com.decisiondesk.decision.plan.QuestionPlan.PlannedDecision;

/**
 * Step 1 "understand" (docs/05 §1): one LLM call at temperature 0 turns the visitor question into a
 * {@link QuestionPlan}. Java validates it; on rejection the LLM gets one retry with the errors, then the caller falls
 * back to the plain RAG path. The LLM plans only: it never decides whether a condition is met.
 */
@Component
public class QuestionPlanner {

    private static final Logger log = LoggerFactory.getLogger(QuestionPlanner.class);
    private static final Pattern KEY = Pattern.compile("[a-z][a-z0-9_]{0,39}");
    private static final Pattern THINK = Pattern.compile("(?s)<think>.*?</think>");
    private static final Set<String> TYPES = Set.of("DIRECT_INFO", "PROCEDURAL", "COMPARISON", "POLICY",
            "MULTI_CONDITION_DECISION", "OUT_OF_SCOPE");

    private static final String SYSTEM_PROMPT = """
            You plan how to answer a visitor's question about an organization's policies. You do NOT answer it and
            you do NOT decide anything. Reply with JSON only.

            questionType, one of:
            - DIRECT_INFO, PROCEDURAL, COMPARISON: a plain information question
            - POLICY: "which category / option applies to me?"
            - MULTI_CONDITION_DECISION: "am I eligible / allowed / can I ...?" given facts about the visitor
            - OUT_OF_SCOPE: not about the organization

            For POLICY and MULTI_CONDITION_DECISION also give:
            - searchQueries: short search phrases, one per condition
            - facts: only values the visitor actually stated (numbers, true/false, short text). Never invent facts.
            - decisions (at most 6), each ONE atomic condition, never two joined by "and":
              {"key": "snake_case", "type": "BOOLEAN" or "CHOICE", "instructions": "a yes/no or which-option
               question about the policy and the applicant", "query": index into searchQueries,
               "facts": [fact names it needs], "options": {"KEY": "meaning"} for CHOICE only (2-10 options)}
            - combine: how the decisions give the final result, using
              "key" (a BOOLEAN decision), {"op": "ALL_OF"|"ANY_OF", "args": [...]}, {"op": "NOT", "arg": ...},
              {"op": "EQUALS"|"NOT_EQUALS", "key": "choice_key", "value": "OPTION"},
              {"op": "IN", "key": "choice_key", "values": ["OPTION", ...]}

            For other types use empty searchQueries, facts, decisions and "combine": null.

            Example question: "I'm in year 2 with a GPA of 3.6 and I already have a sports scholarship. Can I get the
            merit scholarship?"
            Example reply:
            {"questionType": "MULTI_CONDITION_DECISION",
             "searchQueries": ["merit scholarship year of study", "merit scholarship minimum GPA",
                               "merit scholarship combined with other scholarships"],
             "facts": {"yearOfStudy": 2, "gpa": 3.6, "hasSportsScholarship": true},
             "decisions": [
               {"key": "year_ok", "type": "BOOLEAN", "instructions": "Does the student's year of study meet the merit scholarship year requirement?", "query": 0, "facts": ["yearOfStudy"]},
               {"key": "gpa_ok", "type": "BOOLEAN", "instructions": "Does the student's GPA meet the merit scholarship minimum GPA?", "query": 1, "facts": ["gpa"]},
               {"key": "stacking", "type": "CHOICE", "instructions": "How does the policy treat a student who already holds another scholarship?", "query": 2, "facts": ["hasSportsScholarship"],
                "options": {"ALLOWED": "can hold both", "REDUCED": "allowed with a reduced amount", "NOT_ALLOWED": "cannot hold both"}}],
             "combine": {"op": "ALL_OF", "args": ["year_ok", "gpa_ok", {"op": "NOT_EQUALS", "key": "stacking", "value": "NOT_ALLOWED"}]}}
            """;

    private final ChatModel chatModel;
    private final JsonMapper json;
    private final ChatOptions options;
    private final int maxDecisions;

    public QuestionPlanner(ChatModel chatModel, JsonMapper json, DecisionDeskProperties properties) {
        this.chatModel = chatModel;
        this.json = json;
        // Request options replace the configured defaults, so start from them.
        this.options = chatModel.getDefaultOptions().mutate()
                .temperature(properties.decision().planTemperature())
                .build();
        this.maxDecisions = properties.decision().maxDecisions();
    }

    /** A validated plan, or empty when the model fails twice (the caller then uses the RAG path). */
    public Optional<ValidPlan> plan(String question) {
        List<Message> messages = new ArrayList<>(List.of(new SystemMessage(SYSTEM_PROMPT),
                new UserMessage("Visitor question:\n" + question)));
        for (int attempt = 1; attempt <= 2; attempt++) {
            String text = chatModel.call(new Prompt(messages, options)).getResult().getOutput().getText();
            List<String> errors = new ArrayList<>();
            ValidPlan plan = parseAndValidate(text, question, errors);
            if (plan != null) {
                return Optional.of(plan);
            }
            log.info("Question plan rejected (attempt {}): {}", attempt, errors);
            messages.add(new AssistantMessage(text == null ? "" : text));
            messages.add(new UserMessage("The plan is invalid: " + String.join("; ", errors)
                    + ". Reply again with corrected JSON only."));
        }
        return Optional.empty();
    }

    ValidPlan parseAndValidate(String text, String question, List<String> errors) {
        QuestionPlan plan;
        try {
            String body = THINK.matcher(text == null ? "" : text).replaceAll("");
            int start = body.indexOf('{');
            int end = body.lastIndexOf('}');
            if (start < 0 || end <= start) {
                errors.add("reply is not JSON");
                return null;
            }
            plan = json.readValue(body.substring(start, end + 1), QuestionPlan.class);
        } catch (RuntimeException ex) {
            errors.add("reply is not valid JSON for the plan shape");
            return null;
        }
        String type = plan.questionType() == null ? "" : plan.questionType().strip().toUpperCase(Locale.ROOT);
        if (!TYPES.contains(type)) {
            errors.add("unknown questionType " + plan.questionType());
            return null;
        }
        Map<String, Object> facts = plan.facts() == null ? Map.of() : plan.facts();
        QuestionPlan normalized = new QuestionPlan(type, nonNull(plan.searchQueries()),
                facts, normalizeFactNames(nonNull(plan.decisions()), facts), plan.combine());
        if (!normalized.needsDecisions()) {
            return new ValidPlan(normalized, null);
        }
        Expr combine = validateDecisions(normalized, question, errors);
        return errors.isEmpty() ? new ValidPlan(normalized, combine) : null;
    }

    /** Plan validation rules (docs/05 §1). Returns the parsed combine expression. */
    private Expr validateDecisions(QuestionPlan plan, String question, List<String> errors) {
        List<PlannedDecision> decisions = plan.decisions();
        if (decisions.size() > maxDecisions) {
            errors.add("more than " + maxDecisions + " decisions");
        }
        String questionLower = question.toLowerCase(Locale.ROOT);
        plan.facts().forEach((name, value) -> {
            if (!factInQuestion(value, questionLower)) {
                errors.add("fact " + name + "=" + value + " is not stated in the question");
            }
        });

        Map<String, PlannedDecision> byKey = new java.util.LinkedHashMap<>();
        for (PlannedDecision d : decisions) {
            String key = d.key() == null ? "" : d.key().strip();
            if (!KEY.matcher(key).matches()) {
                errors.add("decision key '" + d.key() + "' must be snake_case");
                continue;
            }
            if (byKey.put(key, d) != null) {
                errors.add("duplicate decision key " + key);
            }
            String dType = d.type() == null ? "" : d.type().toUpperCase(Locale.ROOT);
            if (!dType.equals("BOOLEAN") && !dType.equals("CHOICE")) {
                errors.add(key + ": type must be BOOLEAN or CHOICE");
            }
            if (dType.equals("CHOICE") && (d.options() == null || d.options().size() < 2 || d.options().size() > 10)) {
                errors.add(key + ": CHOICE needs 2-10 options");
            }
            if (d.instructions() == null || d.instructions().isBlank() || d.instructions().length() > 300) {
                errors.add(key + ": instructions are required (max 300 characters)");
            }
            if (d.query() == null || d.query() < 0 || d.query() >= plan.searchQueries().size()) {
                errors.add(key + ": query must index searchQueries");
            }
            List<String> facts = d.facts() == null ? List.of() : d.facts();
            if (facts.size() >= 2 && d.instructions() != null
                    && d.instructions().toLowerCase(Locale.ROOT).contains(" and ")) {
                errors.add(key + ": looks like two conditions in one; split it");
            }
            for (String f : facts) {
                if (!factExists(f, plan.facts())) {
                    errors.add(key + ": references fact '" + f + "' that is not in facts (it may have been split "
                            + "or misspelled; use one of " + plan.facts().keySet() + ")");
                }
            }
        }

        Object combineNode = plan.combine();
        if (combineNode == null && decisions.size() == 1) {
            combineNode = decisions.getFirst().key();   // a single decision is its own result
        }
        if (combineNode == null) {
            errors.add("combine is required with more than one decision");
            return null;
        }
        Expr combine;
        try {
            combine = Expr.parse(combineNode);
        } catch (IllegalArgumentException ex) {
            errors.add("combine: " + ex.getMessage());
            return null;
        }
        validateRefs(combine, byKey, errors);
        return combine;
    }

    private static void validateRefs(Expr expr, Map<String, PlannedDecision> byKey, List<String> errors) {
        switch (expr) {
            case Expr.Ref ref -> {
                PlannedDecision d = byKey.get(ref.key());
                if (d == null) {
                    errors.add("combine references unknown key " + ref.key());
                } else if (!"BOOLEAN".equalsIgnoreCase(d.type()) && byKey.size() > 1) {
                    errors.add("combine uses CHOICE " + ref.key() + " as a boolean; use EQUALS or IN");
                }
            }
            case Expr.Equals eq -> checkOptions(eq.key(), Set.of(eq.value()), byKey, errors);
            case Expr.In in -> checkOptions(in.key(), in.values(), byKey, errors);
            case Expr.Not not -> validateRefs(not.arg(), byKey, errors);
            case Expr.AllOf all -> all.args().forEach(a -> validateRefs(a, byKey, errors));
            case Expr.AnyOf any -> any.args().forEach(a -> validateRefs(a, byKey, errors));
        }
    }

    private static void checkOptions(String key, Set<String> values, Map<String, PlannedDecision> byKey,
            List<String> errors) {
        PlannedDecision d = byKey.get(key);
        if (d == null || d.options() == null || !"CHOICE".equalsIgnoreCase(d.type())) {
            errors.add("combine compares " + key + ", which is not a CHOICE decision");
            return;
        }
        Set<String> known = new HashSet<>();
        d.options().keySet().forEach(k -> known.add(k.toUpperCase(Locale.ROOT)));
        for (String v : values) {
            if (!known.contains(v.toUpperCase(Locale.ROOT))) {
                errors.add("combine uses unknown option " + v + " of " + key);
            }
        }
    }

    /** Numbers and text must appear in the question; true/false facts are inferred from wording and allowed. */
    private static boolean factInQuestion(Object value, String questionLower) {
        if (value == null || value instanceof Boolean) {
            return true;
        }
        if (value instanceof Number number) {
            String plain = new java.math.BigDecimal(number.toString()).stripTrailingZeros().toPlainString();
            return questionLower.contains(plain) || questionLower.contains(number.toString());
        }
        String text = value.toString().strip().toLowerCase(Locale.ROOT);
        return text.isEmpty() || text.equals("true") || text.equals("false") || questionLower.contains(text);
    }

    private static <T> List<T> nonNull(List<T> list) {
        return list == null ? List.of() : list;
    }

    /** The LLM can spell a decision's needed fact with different casing than the top-level facts map key
     * (e.g. "gPA" vs "gpa"); rewriting it to the facts map's own casing keeps the rule adapter's word matching and
     * System 1's state consistent, instead of leaking the mismatch into every consumer. */
    private static List<PlannedDecision> normalizeFactNames(List<PlannedDecision> decisions,
            Map<String, Object> facts) {
        if (facts.isEmpty()) {
            return decisions;
        }
        return decisions.stream().map(d -> {
            if (d.facts() == null || d.facts().isEmpty()) {
                return d;
            }
            List<String> canonical = d.facts().stream().map(f -> canonicalFactName(f, facts)).toList();
            return new PlannedDecision(d.key(), d.type(), d.instructions(), d.options(), d.query(), canonical);
        }).toList();
    }

    private static String canonicalFactName(String name, Map<String, Object> facts) {
        if (facts.containsKey(name)) {
            return name;
        }
        for (String k : facts.keySet()) {
            if (k.equalsIgnoreCase(name)) {
                return k;
            }
        }
        return name;
    }

    private static boolean factExists(String name, Map<String, Object> facts) {
        if (facts.containsKey(name)) {
            return true;
        }
        for (String k : facts.keySet()) {
            if (k.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    /** combine is null when the question needs no decisions. */
    public record ValidPlan(QuestionPlan plan, Expr combine) {
    }
}
