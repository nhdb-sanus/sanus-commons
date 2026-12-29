package com.i4u.synthi_ai.sanus.commons.config;

/**
 * Configuration the service can read. One bean per type.
 *
 * @param shape    Java record used as the schema: unknown names are rejected, and its constructor checks consistency
 * @param defaults YAML file shipped with the service, for example {@code config/trust.yml}; it must be valid on its own
 */
public record ConfigType<T>(String name, Class<T> shape, String defaults) {

    public ConfigType {
        if (name == null || !name.matches("[a-z][a-z0-9-]{0,79}")) {
            throw new IllegalArgumentException("Invalid configuration name: " + name);
        }
    }
}
