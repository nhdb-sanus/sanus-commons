package com.i4u.synthi_ai.sanus.commons.security;

import java.util.Collection;
import java.util.Set;

/**
 * Caller identity, taken only from the verified token. Role groups of a business domain stay in the configuration of its service.
 *
 * @param country ISO 3166-1 alpha-2 ; null: the country of the deployment
 */
public record Actor(String id, String nhid, String npi, String organizationOid, String facilityId, String country, String tenantId, Set<String> roles, String correlationId) {

    public static final Actor SYSTEM = new Actor("SYSTEM", null, null, null, null, null, null, Set.of(), null);

    public Actor {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }

    public boolean has(String role) {
        return roles.contains(role);
    }

    public boolean hasAny(Collection<String> wanted) {
        return wanted.stream().anyMatch(roles::contains);
    }

    public boolean worksAt(String oid) {
        return organizationOid != null && organizationOid.equals(oid);
    }

    public boolean isPatient(String patientNhid) {
        return nhid != null && nhid.equals(patientNhid);
    }
}
