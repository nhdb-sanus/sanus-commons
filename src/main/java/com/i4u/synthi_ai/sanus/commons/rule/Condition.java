package com.i4u.synthi_ai.sanus.commons.rule;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Condition written in configuration. One form at a time: {@code all}, {@code any}, {@code not}, or a field compared with a value.
 * <pre>
 * all:
 *   - {field: practitioner.status, op: EQ, value: ACTIVE}
 *   - {field: credentials.types, op: CONTAINS, value: SURGERY_DIPLOMA}
 * </pre>
 * Not a language: no computation and no call, so nothing executable comes from the configuration.
 */
public record Condition(List<Condition> all, List<Condition> any, Condition not, String field, Op op, Object value) {

    /** An absent field only satisfies MISSING: missing data never grants a right, even with NE, NOT_IN or not. */
    public enum Op {EQ, NE, IN, NOT_IN, CONTAINS, GT, GTE, LT, LTE, EXISTS, MISSING}

    private static final int MAX_DEPTH = 10;

    public Condition {
        int forms = (all != null ? 1 : 0) + (any != null ? 1 : 0) + (not != null ? 1 : 0) + (field != null ? 1 : 0);
        if (forms != 1) {
            throw new IllegalArgumentException("A condition is either all, any, not, or a field");
        }
        if (all != null && all.isEmpty() || any != null && any.isEmpty()) {
            throw new IllegalArgumentException("all and any need at least one condition");
        }
        if (field != null) {
            op = op == null ? Op.EQ : op;
            boolean alone = op == Op.EXISTS || op == Op.MISSING;
            if (alone != (value == null)) {
                throw new IllegalArgumentException(alone ? op + " takes no value: " + field : "Value expected: " + field);
            }
            if ((op == Op.IN || op == Op.NOT_IN) && !(value instanceof Collection<?>)) {
                throw new IllegalArgumentException("List expected: " + field);
            }
        } else if (op != null || value != null) {
            throw new IllegalArgumentException("op and value need a field");
        }
        if (Math.max(Math.max(depth(all), depth(any)), not == null ? 0 : not.depth()) >= MAX_DEPTH) {
            throw new IllegalArgumentException("Condition nested too deeply");
        }
    }

    public static Condition of(String field, Op op, Object value) {
        return new Condition(null, null, null, field, op, value);
    }

    private int depth() {
        return 1 + Math.max(Math.max(depth(all), depth(any)), not == null ? 0 : not.depth());
    }

    private static int depth(List<Condition> conditions) {
        return conditions == null ? 0 : conditions.stream().mapToInt(Condition::depth).max().orElse(0);
    }

    public boolean test(Map<String, ?> facts) {
        return Boolean.TRUE.equals(evaluate(facts));
    }

    /** @return null when the answer depends on missing data */
    private Boolean evaluate(Map<String, ?> facts) {
        if (all != null) {
            return combine(all, facts, false);
        }
        if (any != null) {
            return combine(any, facts, true);
        }
        if (not != null) {
            Boolean inner = not.evaluate(facts);
            return inner == null ? null : !inner;
        }
        Object found = read(facts, field);
        if (op == Op.EXISTS || op == Op.MISSING) {
            return (found != null) == (op == Op.EXISTS);
        }
        if (found == null) {
            return null;
        }
        return switch (op) {
            case EQ -> same(found, value);
            case NE -> !same(found, value);
            case IN -> ((Collection<?>) value).stream().anyMatch(v -> same(found, v));
            case NOT_IN -> ((Collection<?>) value).stream().noneMatch(v -> same(found, v));
            case CONTAINS -> found instanceof Collection<?> c && c.stream().anyMatch(v -> same(v, value));
            case GT -> compare(found, value) > 0;
            case GTE -> compare(found, value) >= 0;
            case LT -> compare(found, value) < 0;
            case LTE -> compare(found, value) <= 0;
            case EXISTS, MISSING -> throw new IllegalStateException();
        };
    }

    /** @param decisive answer that overrides all others: false for all, true for any */
    private static Boolean combine(List<Condition> conditions, Map<String, ?> facts, boolean decisive) {
        Boolean result = !decisive;
        for (Condition c : conditions) {
            Boolean one = c.evaluate(facts);
            if (one == null) {
                result = null;
            } else if (one == decisive) {
                return decisive;
            }
        }
        return result;
    }

    private static Object read(Map<String, ?> facts, String path) {
        Object at = facts;
        for (String step : path.split("\\.")) {
            if (!(at instanceof Map<?, ?> map)) {
                return null;
            }
            at = map.get(step);
        }
        return at;
    }

    private static boolean same(Object a, Object b) {
        if (a instanceof Number && b instanceof Number) {
            return compare(a, b) == 0;
        }
        return a != null && b != null && a.toString().equals(b.toString());
    }

    private static int compare(Object a, Object b) {
        if (a instanceof Number && b instanceof Number) {
            return new BigDecimal(a.toString()).compareTo(new BigDecimal(b.toString()));
        }
        if (a instanceof LocalDate d) {
            return d.compareTo(LocalDate.parse(b.toString()));
        }
        if (a instanceof Instant i) {
            return i.compareTo(Instant.parse(b.toString()));
        }
        throw new IllegalArgumentException("Cannot compare " + a.getClass().getSimpleName() + " with " + b.getClass().getSimpleName());
    }
}
