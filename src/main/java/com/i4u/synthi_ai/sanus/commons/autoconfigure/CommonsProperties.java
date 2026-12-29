package com.i4u.synthi_ai.sanus.commons.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.Set;

/**
 * @param environment name read at the ENVIRONMENT level of the configuration
 * @param country     ISO 3166-1 alpha-2 code of the deployment; mandatory, no country is assumed
 */
@ConfigurationProperties("sanus.commons")
public record CommonsProperties(@DefaultValue("default") String environment, String country, @DefaultValue Config config, @DefaultValue Outbox outbox,
                                @DefaultValue Idempotency idempotency) {

    /** Without a role, the administration API does not exist. */
    public record Config(@DefaultValue Set<String> adminRoles, @DefaultValue Set<String> tenantRoles, @DefaultValue("10s") Duration refresh) {
    }

    public record Outbox(@DefaultValue("1s") Duration poll, @DefaultValue("200") int batch, @DefaultValue("7d") Duration retention, @DefaultValue("1h") Duration cleanup) {
    }

    /** {@code retention}: beyond it, a repeat is handled as a new request. */
    public record Idempotency(@DefaultValue("30d") Duration retention, @DefaultValue("1h") Duration cleanup) {
    }
}
