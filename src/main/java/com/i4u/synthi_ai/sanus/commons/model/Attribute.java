package com.i4u.synthi_ai.sanus.commons.model;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Additional field defined in configuration, with its type, limits, default value and description.
 *
 * @param description  what the field is for, by language
 * @param vocabulary   list of accepted codes, for type CODE
 * @param defaultValue value used when the field is absent
 * @param personal     personal data: never in an event or a log
 * @param visibleTo    roles that read the field; empty: everyone who reads the record
 */
public record Attribute(Map<String, String> labels, Map<String, String> description, Type type, String vocabulary, boolean required, boolean multiple,
                        BigDecimal min, BigDecimal max, String unit, String pattern, Integer maxLength, Object defaultValue, boolean personal,
                        Set<String> visibleTo, Boolean enabled) {

    public enum Type {TEXT, NUMBER, INTEGER, BOOLEAN, DATE, INSTANT, CODE}

    private static final int MAX_LENGTH = 2000;

    public Attribute {
        labels = labels == null ? Map.of() : labels;
        description = description == null ? Map.of() : description;
        type = type == null ? Type.TEXT : type;
        maxLength = maxLength == null ? MAX_LENGTH : maxLength;
        visibleTo = visibleTo == null ? Set.of() : visibleTo;
        enabled = enabled == null || enabled;
        if (pattern != null) {
            Pattern.compile(pattern);
        }
        if (min != null && max != null && min.compareTo(max) > 0) {
            throw new IllegalArgumentException("Inverted limits: " + min + " and " + max);
        }
    }
}
