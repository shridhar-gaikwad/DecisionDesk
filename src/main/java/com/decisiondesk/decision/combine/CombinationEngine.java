package com.decisiondesk.decision.combine;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.decisiondesk.decision.DecisionResult;
import com.decisiondesk.decision.DecisionResult.Status;

/**
 * Three-valued combination (docs/05 §5). ALL_OF is FALSE as soon as one input is FALSE, even when others are
 * UNKNOWN; ANY_OF is TRUE as soon as one is TRUE. Each result carries the decision keys that determined it, so the
 * verdict can name its reasons and its overall confidence (the minimum of those inputs).
 */
@Component
public class CombinationEngine {

    public enum Tri {
        TRUE, FALSE, UNKNOWN;

        Tri not() {
            return this == TRUE ? FALSE : this == FALSE ? TRUE : UNKNOWN;
        }

        static Tri of(boolean value) {
            return value ? TRUE : FALSE;
        }
    }

    /** value plus the keys of the inputs that determined it */
    public record Combined(Tri value, Set<String> because) {
    }

    public Combined evaluate(Expr expr, Map<String, DecisionResult> decisions) {
        return switch (expr) {
            case Expr.Ref ref -> leaf(ref.key(), decisions, d -> Tri.of("TRUE".equals(d.value())));
            case Expr.Equals eq -> leaf(eq.key(), decisions,
                    d -> Tri.of(eq.value().equalsIgnoreCase(d.value()) != eq.negated()));
            case Expr.In in -> leaf(in.key(), decisions,
                    d -> Tri.of(in.values().stream().anyMatch(v -> v.equalsIgnoreCase(d.value()))));
            case Expr.Not not -> {
                Combined inner = evaluate(not.arg(), decisions);
                yield new Combined(inner.value().not(), inner.because());
            }
            case Expr.AllOf all -> junction(all.args(), decisions, Tri.FALSE, Tri.TRUE);
            case Expr.AnyOf any -> junction(any.args(), decisions, Tri.TRUE, Tri.FALSE);
        };
    }

    /**
     * ALL_OF: dominant FALSE, identity TRUE. ANY_OF: dominant TRUE, identity FALSE.
     * Any dominant input decides; all identity inputs give identity; otherwise UNKNOWN because of the unknown inputs.
     */
    private Combined junction(List<Expr> args, Map<String, DecisionResult> decisions, Tri dominant, Tri identity) {
        Set<String> dominantKeys = new LinkedHashSet<>();
        Set<String> unknownKeys = new LinkedHashSet<>();
        Set<String> allKeys = new LinkedHashSet<>();
        for (Expr arg : args) {
            Combined c = evaluate(arg, decisions);
            allKeys.addAll(c.because());
            if (c.value() == dominant) {
                dominantKeys.addAll(c.because());
            } else if (c.value() == Tri.UNKNOWN) {
                unknownKeys.addAll(c.because());
            }
        }
        if (!dominantKeys.isEmpty()) {
            return new Combined(dominant, dominantKeys);
        }
        if (unknownKeys.isEmpty()) {
            return new Combined(identity, allKeys);
        }
        return new Combined(Tri.UNKNOWN, unknownKeys);
    }

    private static Combined leaf(String key, Map<String, DecisionResult> decisions,
            java.util.function.Function<DecisionResult, Tri> decided) {
        DecisionResult d = decisions.get(key);
        Tri value = d != null && d.status() == Status.DECIDED ? decided.apply(d) : Tri.UNKNOWN;
        return new Combined(value, Set.of(key));
    }
}
