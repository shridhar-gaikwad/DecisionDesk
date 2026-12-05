package com.decisiondesk.decision.system1;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Pure numeric comparisons (docs/05 §4): when a BOOLEAN decision needs one numeric fact and the policy text states
 * exactly one threshold ("a GPA of at least 3.5", "year 2 or above"), Java compares the numbers instead of asking
 * System 1. Two or more thresholds, or none, means the rule does not apply and System 1 decides.
 */
@Component
public class RuleAdapter {

    private static final String NUM = "(\\d+(?:\\.\\d+)?)";
    private static final List<Rule> RULES = List.of(
            new Rule(Pattern.compile("(?:at least|minimum(?: of)?|not less than|no less than|≥)\\s*(?:a |an )?(?:\\w+ ){0,3}?" + NUM), ">="),
            new Rule(Pattern.compile(NUM + "\\s*(?:\\w+ )?or (?:above|higher|more|greater|over)"), ">="),
            new Rule(Pattern.compile("(?:at most|maximum(?: of)?|no more than|not more than|up to|≤)\\s*(?:a |an )?(?:\\w+ ){0,3}?" + NUM), "<="),
            new Rule(Pattern.compile(NUM + "\\s*(?:\\w+ )?or (?:below|less|fewer|lower|under)"), "<="),
            new Rule(Pattern.compile("(?:more than|greater than|above|over|exceeding)\\s*(?:a |an )?" + NUM), ">"),
            new Rule(Pattern.compile("(?:less than|fewer than|below|under)\\s*(?:a |an )?" + NUM), "<"));

    private record Rule(Pattern pattern, String op) {
    }

    private record Threshold(String op, BigDecimal value) {
    }

    /** TRUE / FALSE when the rule applies; empty when System 1 should decide. */
    public Optional<Boolean> compare(String factName, Object fact, String policyText) {
        if (!(fact instanceof Number number) || policyText == null) {
            return Optional.empty();
        }
        String text = policyText.toLowerCase(Locale.ROOT);
        List<Threshold> found = new ArrayList<>();
        for (Rule rule : RULES) {
            Matcher m = rule.pattern().matcher(text);
            while (m.find()) {
                if (!nearFactName(text, m.start(), m.end(), factName)) {
                    continue;
                }
                Threshold t = new Threshold(rule.op(), new BigDecimal(m.group(1)));
                if (!found.contains(t)) {
                    found.add(t);
                }
            }
        }
        if (found.size() != 1) {
            return Optional.empty();
        }
        Threshold t = found.getFirst();
        int cmp = new BigDecimal(number.toString()).compareTo(t.value());
        return Optional.of(switch (t.op()) {
            case ">=" -> cmp >= 0;
            case ">" -> cmp > 0;
            case "<=" -> cmp <= 0;
            default -> cmp < 0;
        });
    }

    /** The threshold must sit next to a word of the fact name ("gpa", "year"), so a nearby credit limit is not used for a GPA. */
    private static boolean nearFactName(String text, int start, int end, String factName) {
        String window = text.substring(Math.max(0, start - 60), Math.min(text.length(), end + 30));
        for (String word : factName.split("(?<=[a-z])(?=[A-Z])|_|-|\\s+")) {
            String w = word.toLowerCase(Locale.ROOT);
            if (w.length() >= 3 && !w.equals("has") && !w.equals("number") && window.contains(w)) {
                return true;
            }
        }
        return false;
    }
}
