package com.i4u.synthi_ai.sanus.commons.template;

import com.i4u.synthi_ai.sanus.commons.model.Attribute;
import com.i4u.synthi_ai.sanus.commons.model.Catalog;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.i4u.synthi_ai.sanus.commons.error.PlatformException.check;

/**
 * Message, document or export template, by language. {@code {{name}}} is replaced by the declared value. No logic in the text.
 * Stored in {@code ConfigStore}, which gives it versions, history, rollback and differences by country or organization.
 *
 * @param format    HTML: values are escaped. CSV: protected against formulas. TEXT: unchanged
 * @param fallback  language used when the requested one does not exist
 * @param variables expected values; an undeclared name in the text is rejected
 * @param example   preview values
 */
public record TextTemplate(Format format, String fallback, Map<String, Text> texts, Map<String, Attribute> variables, Map<String, Object> example) {

    public enum Format {TEXT, HTML, CSV}

    public record Text(String title, String body) {

        public Text {
            if (body == null) {
                throw new IllegalArgumentException("Empty text");
            }
            title = title == null ? "" : title;
        }
    }

    private static final Pattern PLACE = Pattern.compile("\\{\\{\\s*([A-Za-z][A-Za-z0-9_]*)\\s*}}");
    private static final String VALUES = "values";

    public TextTemplate {
        format = format == null ? Format.TEXT : format;
        texts = texts == null ? Map.of() : texts;
        variables = variables == null ? Map.of() : variables;
        example = example == null ? Map.of() : example;
        if (!texts.containsKey(fallback)) {
            throw new IllegalArgumentException("No text in the fallback language: " + fallback);
        }
        for (var text : texts.entrySet()) {
            for (String part : List.of(text.getValue().title(), text.getValue().body())) {
                Matcher m = PLACE.matcher(part);
                while (m.find()) {
                    if (!variables.containsKey(m.group(1))) {
                        throw new IllegalArgumentException("Undeclared variable in text " + text.getKey() + ": " + m.group(1));
                    }
                }
                if (PLACE.matcher(part).replaceAll("").contains("{{")) {
                    throw new IllegalArgumentException("Unbalanced braces in text " + text.getKey());
                }
            }
        }
        // Also checks the types. No code list here: the service formats codes before rendering.
        new Catalog(null, Map.of(VALUES, variables));
    }

    /** @param locale for example {@code en-KE}, then {@code en}, then the fallback language */
    public Text render(String locale, Map<String, Object> values) {
        Map<String, Object> accepted = new Catalog(null, Map.of(VALUES, variables)).accept(VALUES, values);
        Text text = locale == null ? null : texts.get(locale);
        if (text == null && locale != null) {
            text = texts.get(locale.split("-")[0]);
        }
        Text chosen = text == null ? texts.get(fallback) : text;
        return new Text(fill(chosen.title(), accepted), fill(chosen.body(), accepted));
    }

    /** Every language with the example values. */
    public Map<String, Text> preview() {
        check(!example.isEmpty() || variables.isEmpty(), "No example values");
        return texts.keySet().stream().collect(Collectors.toMap(l -> l, l -> render(l, example), (a, b) -> a, LinkedHashMap::new));
    }

    private String fill(String text, Map<String, Object> values) {
        return PLACE.matcher(text).replaceAll(m -> Matcher.quoteReplacement(protect(values.get(m.group(1)))));
    }

    private String protect(Object value) {
        String text = value == null ? "" : value instanceof List<?> l ? l.stream().map(String::valueOf).collect(Collectors.joining(", ")) : value.toString();
        return switch (format) {
            case TEXT -> text;
            case HTML -> text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
            // A spreadsheet runs a cell that starts with = + - or @.
            case CSV -> '"' + (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0 && !(value instanceof Number) ? "'" : "") + text.replace("\"", "\"\"") + '"';
        };
    }
}
