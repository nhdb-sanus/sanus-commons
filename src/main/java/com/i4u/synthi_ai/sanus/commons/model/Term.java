package com.i4u.synthi_ai.sanus.commons.model;

import java.util.Map;

/**
 * Code of a list. Disable a code instead of removing it: old records keep their value.
 *
 * @param system     source terminology, for example ISCO-08
 * @param properties settings read by the service
 */
public record Term(Map<String, String> labels, String system, Boolean enabled, Map<String, String> properties) {

    public Term {
        labels = labels == null ? Map.of() : labels;
        properties = properties == null ? Map.of() : properties;
        enabled = enabled == null || enabled;
    }
}
