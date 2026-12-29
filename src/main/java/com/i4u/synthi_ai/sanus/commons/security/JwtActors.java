package com.i4u.synthi_ai.sanus.commons.security;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Reads Keycloak claims. No HTTP header can change the identity, the roles, the country or the tenant. */
public final class JwtActors {

    public static final String CORRELATION_HEADER = "X-Correlation-Id";

    private JwtActors() {
    }

    /** @param correlationId header value, replaced when absent or suspicious */
    public static Actor from(Jwt jwt, String correlationId) {
        String organization = jwt.getClaimAsString("organization_oid");
        return new Actor(jwt.getSubject(), jwt.getClaimAsString("nhid"), jwt.getClaimAsString("npi"),
                organization != null ? organization : jwt.getClaimAsString("org_id"),
                jwt.getClaimAsString("facility_id"), jwt.getClaimAsString("country"), jwt.getClaimAsString("tenant_id"), roles(jwt), correlation(correlationId));
    }

    /** Only realm roles count. */
    public static Set<String> roles(Jwt jwt) {
        return jwt.getClaim("realm_access") instanceof Map<?, ?> access && access.get("roles") instanceof Collection<?> roles
                ? roles.stream().map(String::valueOf).collect(Collectors.toUnmodifiableSet()) : Set.of();
    }

    public static JwtAuthenticationConverter converter() {
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> roles(jwt).stream().<GrantedAuthority>map(role -> new SimpleGrantedAuthority("ROLE_" + role)).toList());
        return converter;
    }

    static String correlation(String value) {
        return value != null && value.matches("[A-Za-z0-9._-]{1,100}") ? value : UUID.randomUUID().toString();
    }
}
