package com.i4u.synthi_ai.sanus.commons.config;

import com.i4u.synthi_ai.sanus.commons.model.Json;
import com.i4u.synthi_ai.sanus.commons.security.Actor;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

/** Features switched on by country or tenant (levels of {@link ConfigStore}), by segment or for a share of the callers. */
public class Features {

    public static final ConfigType<Flags> TYPE = new ConfigType<>("features", Flags.class, "config/features.yml");

    public record Flags(Map<String, Flag> flags) {

        public Flags {
            flags = flags == null ? Map.of() : flags;
        }
    }

    /**
     * Everything listed is required.
     *
     * @param percentage share of the callers, 0 to 100; a given caller always gets the same answer
     */
    public record Flag(boolean enabled, Set<String> roles, Set<String> organizations, Integer percentage, Instant from, Instant to, String description) {

        public Flag {
            roles = roles == null ? Set.of() : roles;
            organizations = organizations == null ? Set.of() : organizations;
            percentage = percentage == null ? 100 : percentage;
            if (percentage < 0 || percentage > 100) {
                throw new IllegalArgumentException("Percentage must be 0 to 100: " + percentage);
            }
        }
    }

    private final ConfigStore store;
    private final Clock clock;

    public Features(ConfigStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    /** An unknown feature is off. */
    public boolean on(String name, Actor actor) {
        Flag f = store.get(TYPE, Place.of(actor)).flags().get(name);
        Instant now = clock.instant();
        return f != null && f.enabled() && (f.roles().isEmpty() || actor.hasAny(f.roles()))
                && (f.organizations().isEmpty() || actor.organizationOid() != null && f.organizations().contains(actor.organizationOid()))
                && (f.from() == null || !now.isBefore(f.from())) && (f.to() == null || now.isBefore(f.to()))
                && bucket(name, actor.id()) < f.percentage();
    }

    static int bucket(String name, String subject) {
        return (int) (Long.parseLong(Json.sha256(name + ':' + subject).substring(0, 8), 16) % 100);
    }
}
