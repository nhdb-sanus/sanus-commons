package com.i4u.synthi_ai.sanus.@package@;

import com.i4u.synthi_ai.sanus.commons.config.ConfigType;
import com.i4u.synthi_ai.sanus.commons.flow.Flow;
import com.i4u.synthi_ai.sanus.commons.model.Catalog;

import java.util.Set;

/**
 * Rules changed without a restart, by environment, country, tenant or organization.
 *
 * @param readers    roles that read everything; others read what belongs to their organization
 * @param writers    roles that create and change, for their organization
 * @param purgeYears retention period
 */
public record @Element@Rules(Flow flow, Catalog catalog, Set<String> readers, Set<String> writers, int purgeYears) {

    static final String ELEMENT = "@ELEMENT@";
    static final ConfigType<@Element@Rules> TYPE = new ConfigType<>("@element@", @Element@Rules.class, "config/@element@.yml");

    public @Element@Rules {
        if (flow == null || catalog == null || writers == null || writers.isEmpty() || purgeYears < 1) {
            throw new IllegalArgumentException("flow, catalog, writers and purgeYears are required");
        }
        readers = readers == null ? Set.of() : readers;
    }
}
