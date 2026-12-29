package com.i4u.synthi_ai.sanus.commons.template;

import com.i4u.synthi_ai.sanus.commons.config.Previewable;
import com.i4u.synthi_ai.sanus.commons.error.PlatformException.Kind;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.i4u.synthi_ai.sanus.commons.error.PlatformException.require;

/** Templates of a service, declared as a {@code ConfigType}. Each one must render with its example values. */
public record Templates(Map<String, TextTemplate> templates) implements Previewable {

    public Templates {
        templates = templates == null ? Map.of() : templates;
        templates.forEach((name, t) -> {
            try {
                t.preview();
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("Template " + name + ": " + e.getMessage(), e);
            }
        });
    }

    public TextTemplate.Text render(String name, String locale, Map<String, Object> values) {
        TextTemplate template = templates.get(name);
        require(template != null, Kind.NOT_FOUND, "Unknown template: " + name);
        return template.render(locale, values);
    }

    @Override
    public Object preview() {
        Map<String, Object> all = new LinkedHashMap<>();
        templates.forEach((name, t) -> all.put(name, t.preview()));
        return all;
    }
}
