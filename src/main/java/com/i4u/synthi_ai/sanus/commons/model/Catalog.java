package com.i4u.synthi_ai.sanus.commons.model;

import com.i4u.synthi_ai.sanus.commons.model.Attribute.Type;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import static com.i4u.synthi_ai.sanus.commons.error.PlatformException.check;

/**
 * Part of the model defined in configuration: code lists, and additional fields by element type.
 * Adding a code or a field needs no code change.
 */
public record Catalog(Map<String, Map<String, Term>> vocabularies, Map<String, Map<String, Attribute>> attributes) {

    private static final int MAX_VALUES = 100;

    public Catalog {
        vocabularies = vocabularies == null ? Map.of() : vocabularies;
        attributes = attributes == null ? Map.of() : attributes;
        for (var element : attributes.entrySet()) {
            for (var field : element.getValue().entrySet()) {
                String name = element.getKey() + "." + field.getKey();
                Attribute a = field.getValue();
                if (a.type() == Type.CODE && (a.vocabulary() == null || !vocabularies.containsKey(a.vocabulary()))) {
                    throw new IllegalArgumentException("Unknown list for field " + name + ": " + a.vocabulary());
                }
                if (a.defaultValue() != null) {
                    try {
                        value(vocabularies, name, a, a.defaultValue());
                    } catch (RuntimeException e) {
                        throw new IllegalArgumentException("Default value rejected: " + e.getMessage(), e);
                    }
                }
            }
        }
    }

    /** @return the code, when null or usable */
    public String code(String vocabulary, String code) {
        return code(vocabularies, vocabulary, code);
    }

    private static String code(Map<String, Map<String, Term>> vocabularies, String vocabulary, String code) {
        if (code != null) {
            Term term = vocabularies.getOrDefault(vocabulary, Map.of()).get(code);
            check(term != null && term.enabled(), "Unknown code in list " + vocabulary + ": " + code);
        }
        return code;
    }

    /** Setting carried by a code, even a disabled one: old records must stay readable. */
    public String property(String vocabulary, String code, String name, String otherwise) {
        Term term = code == null ? null : vocabularies.getOrDefault(vocabulary, Map.of()).get(code);
        return term == null ? otherwise : term.properties().getOrDefault(name, otherwise);
    }

    /** Checks the fields of a new or changed element, and adds default values. */
    public Map<String, Object> accept(String element, Map<String, Object> values) {
        Map<String, Attribute> known = attributes.getOrDefault(element, Map.of());
        Map<String, Object> accepted = new LinkedHashMap<>();
        if (values != null) {
            values.forEach((name, value) -> {
                Attribute a = known.get(name);
                check(a != null && a.enabled(), "Unknown field: " + name);
                if (value != null && !(value instanceof List<?> list && list.isEmpty())) {
                    accepted.put(name, value(vocabularies, name, a, value));
                }
            });
        }
        known.forEach((name, a) -> {
            if (a.enabled() && a.defaultValue() != null) {
                accepted.putIfAbsent(name, a.defaultValue());
            }
            check(!a.required() || !a.enabled() || accepted.containsKey(name), "Required field: " + name);
        });
        return accepted;
    }

    /** Fields these roles may read. A field removed from the configuration is shown to nobody. */
    public Map<String, Object> visible(String element, Map<String, Object> values, Set<String> roles) {
        Map<String, Attribute> known = attributes.getOrDefault(element, Map.of());
        Map<String, Object> visible = new LinkedHashMap<>(values);
        visible.keySet().removeIf(name -> {
            Attribute a = known.get(name);
            return a == null || !a.visibleTo().isEmpty() && a.visibleTo().stream().noneMatch(roles::contains);
        });
        return visible;
    }

    private static Object value(Map<String, Map<String, Term>> vocabularies, String name, Attribute a, Object value) {
        if (!a.multiple()) {
            return one(vocabularies, name, a, value);
        }
        check(value instanceof List<?> l && l.size() <= MAX_VALUES && l.stream().allMatch(Objects::nonNull), "List expected: " + name);
        return ((List<?>) value).stream().map(v -> one(vocabularies, name, a, v)).toList();
    }

    private static Object one(Map<String, Map<String, Term>> vocabularies, String name, Attribute a, Object value) {
        switch (a.type()) {
            case BOOLEAN -> check(value instanceof Boolean, "Boolean expected: " + name);
            case NUMBER, INTEGER -> {
                check(value instanceof Number, "Number expected: " + name);
                BigDecimal n = new BigDecimal(value.toString());
                check(a.type() == Type.NUMBER || n.stripTrailingZeros().scale() <= 0, "Integer expected: " + name);
                check((a.min() == null || n.compareTo(a.min()) >= 0) && (a.max() == null || n.compareTo(a.max()) <= 0), "Value out of range: " + name);
            }
            default -> {
                check(value instanceof String s && !s.isBlank() && s.length() <= a.maxLength(), "Text of at most " + a.maxLength() + " characters expected: " + name);
                String text = (String) value;
                check(a.pattern() == null || Pattern.matches(a.pattern(), text), "Invalid format: " + name);
                if (a.type() == Type.CODE) {
                    code(vocabularies, a.vocabulary(), text);
                } else if (a.type() != Type.TEXT) {
                    check(isTime(a.type(), text), "Invalid date: " + name);
                }
            }
        }
        return value;
    }

    private static boolean isTime(Type type, String text) {
        try {
            Object ignored = type == Type.DATE ? LocalDate.parse(text) : Instant.parse(text);
            return true;
        } catch (DateTimeParseException e) {
            return false;
        }
    }
}
