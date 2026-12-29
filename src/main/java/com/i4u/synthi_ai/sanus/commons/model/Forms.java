package com.i4u.synthi_ai.sanus.commons.model;

import com.i4u.synthi_ai.sanus.commons.model.Attribute.Type;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Describes configured fields as JSON Schema 2020-12: a screen builds its form with the rules the server will enforce. */
public final class Forms {

    private Forms() {
    }

    /** @param roles caller roles: fields they may not read are left out */
    public static Map<String, Object> schema(Catalog catalog, String element, String language, Set<String> roles) {
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        catalog.attributes().getOrDefault(element, Map.of()).forEach((name, a) -> {
            if (!a.enabled() || !a.visibleTo().isEmpty() && a.visibleTo().stream().noneMatch(roles::contains)) {
                return;
            }
            Map<String, Object> field = new LinkedHashMap<>();
            field.put("title", label(a.labels(), language, name));
            if (!a.description().isEmpty()) {
                field.put("description", label(a.description(), language, name));
            }
            if (a.defaultValue() != null) {
                field.put("default", a.defaultValue());
            }
            Map<String, Object> value = value(catalog, a, language);
            if (a.multiple()) {
                field.put("type", "array");
                field.put("items", value);
            } else {
                field.putAll(value);
            }
            if (a.unit() != null) {
                field.put("x-unit", a.unit());
            }
            properties.put(name, field);
            if (a.required() && a.defaultValue() == null) {
                required.add(name);
            }
        });
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("$schema", "https://json-schema.org/draft/2020-12/schema");
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        schema.put("properties", properties);
        schema.put("required", required);
        return schema;
    }

    private static Map<String, Object> value(Catalog catalog, Attribute a, String language) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("type", switch (a.type()) {
            case NUMBER -> "number";
            case INTEGER -> "integer";
            case BOOLEAN -> "boolean";
            default -> "string";
        });
        if (a.type() == Type.CODE) {
            value.put("oneOf", catalog.vocabularies().get(a.vocabulary()).entrySet().stream().filter(t -> t.getValue().enabled())
                    .map(t -> Map.of("const", t.getKey(), "title", label(t.getValue().labels(), language, t.getKey()))).toList());
        } else if (a.type() == Type.DATE || a.type() == Type.INSTANT) {
            value.put("format", a.type() == Type.DATE ? "date" : "date-time");
        } else if (a.type() == Type.TEXT) {
            value.put("minLength", 1);
            value.put("maxLength", a.maxLength());
        }
        if (a.pattern() != null) {
            // The server matches the whole text; JSON Schema searches within it.
            value.put("pattern", "^(?:" + a.pattern() + ")$");
        }
        if (a.min() != null) {
            value.put("minimum", a.min());
        }
        if (a.max() != null) {
            value.put("maximum", a.max());
        }
        return value;
    }

    private static String label(Map<String, String> labels, String language, String otherwise) {
        return labels.getOrDefault(language, labels.isEmpty() ? otherwise : labels.values().iterator().next());
    }
}
