package com.decisiondesk.decision.combine;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Combination expression over decision keys (docs/05, step 5). Parsed from the plan's JSON:
 * <pre>
 * "gpa_ok"                                            Ref (a BOOLEAN decision, or the answer of a CHOICE)
 * {"op": "ALL_OF" | "ANY_OF", "args": [ ... ]}
 * {"op": "NOT", "arg": ... }
 * {"op": "EQUALS" | "NOT_EQUALS", "key": "stacking", "value": "NOT_ALLOWED"}
 * {"op": "IN", "key": "stacking", "values": ["ALLOWED", "REDUCED"]}
 * </pre>
 */
public sealed interface Expr {

    int MAX_DEPTH = 6;

    record Ref(String key) implements Expr {
    }

    record AllOf(List<Expr> args) implements Expr {
    }

    record AnyOf(List<Expr> args) implements Expr {
    }

    record Not(Expr arg) implements Expr {
    }

    record Equals(String key, String value, boolean negated) implements Expr {
    }

    record In(String key, Set<String> values) implements Expr {
    }

    /** Keys referenced anywhere in the expression. */
    default void collectKeys(Set<String> into) {
        switch (this) {
            case Ref ref -> into.add(ref.key());
            case AllOf all -> all.args().forEach(arg -> arg.collectKeys(into));
            case AnyOf any -> any.args().forEach(arg -> arg.collectKeys(into));
            case Not not -> not.arg().collectKeys(into);
            case Equals eq -> into.add(eq.key());
            case In in -> into.add(in.key());
        }
    }

    static Expr parse(Object node) {
        return parse(node, 0);
    }

    private static Expr parse(Object node, int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("combine expression is too deep");
        }
        if (node instanceof String key) {
            return new Ref(key.strip());
        }
        if (!(node instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("combine node must be a key or an object");
        }
        String op = String.valueOf(map.get("op")).strip().toUpperCase(Locale.ROOT);
        return switch (op) {
            case "ALL_OF", "AND" -> new AllOf(parseArgs(map.get("args"), depth));
            case "ANY_OF", "OR" -> new AnyOf(parseArgs(map.get("args"), depth));
            case "NOT" -> new Not(parse(map.containsKey("arg") ? map.get("arg") : single(map.get("args")), depth + 1));
            case "EQUALS", "NOT_EQUALS" -> new Equals(text(map.get("key")), text(map.get("value")),
                    op.equals("NOT_EQUALS"));
            case "IN" -> new In(text(map.get("key")), values(map.get("values")));
            case "REF", "KEY" -> new Ref(text(map.get("key")));
            default -> throw new IllegalArgumentException("unknown combine op: " + op);
        };
    }

    private static List<Expr> parseArgs(Object args, int depth) {
        if (!(args instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalArgumentException("ALL_OF / ANY_OF need a non-empty args list");
        }
        List<Expr> parsed = new ArrayList<>(list.size());
        for (Object arg : list) {
            parsed.add(parse(arg, depth + 1));
        }
        return parsed;
    }

    private static Object single(Object args) {
        if (args instanceof List<?> list && list.size() == 1) {
            return list.getFirst();
        }
        throw new IllegalArgumentException("NOT needs exactly one argument");
    }

    private static String text(Object value) {
        if (value == null || String.valueOf(value).isBlank()) {
            throw new IllegalArgumentException("combine node is missing a key or value");
        }
        return String.valueOf(value).strip();
    }

    private static Set<String> values(Object values) {
        if (!(values instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalArgumentException("IN needs a non-empty values list");
        }
        return list.stream().map(Expr::text).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
