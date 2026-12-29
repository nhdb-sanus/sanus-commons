package com.i4u.synthi_ai.sanus.commons.config;

import com.i4u.synthi_ai.sanus.commons.security.Actor;

/**
 * For whom a configuration is read. The environment comes from the deployment, never from the caller.
 *
 * @param country ISO 3166-1 alpha-2 ; null: the country of the deployment
 */
public record Place(String country, String tenant, String entity) {

    public static final Place COMMON = new Place(null, null, null);

    public Place {
        if (entity != null && tenant == null) {
            throw new IllegalArgumentException("An entity belongs to a tenant");
        }
    }

    public static Place of(Actor actor) {
        return new Place(actor.country(), actor.tenantId(), actor.tenantId() == null ? null : actor.organizationOid());
    }

    public static Place country(String country) {
        return new Place(country, null, null);
    }
}
