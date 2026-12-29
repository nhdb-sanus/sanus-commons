package com.i4u.synthi_ai.sanus.commons.config;

import com.i4u.synthi_ai.sanus.commons.error.PlatformException.Kind;
import com.i4u.synthi_ai.sanus.commons.model.Json;
import com.i4u.synthi_ai.sanus.commons.security.Actor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static com.i4u.synthi_ai.sanus.commons.error.PlatformException.check;
import static com.i4u.synthi_ai.sanus.commons.error.PlatformException.require;

/**
 * Business configuration, changed without a restart. From general to specific: shipped file, GLOBAL, ENVIRONMENT, COUNTRY, TENANT, ENTITY.
 * Each level only writes its differences: objects are merged, a list or a value replaces, {@code null} removes.
 * <p>
 * A publication is refused when it breaks any existing result. The latest published version that is in force wins.
 */
public class ConfigStore {

    public enum Level {GLOBAL, ENVIRONMENT, COUNTRY, TENANT, ENTITY}

    /** {@code target}: empty for GLOBAL, then {@code production}, {@code KE}, {@code KE/tenant}, {@code KE/tenant/entity}. */
    public record Version(long id, String type, Level level, String target, int version, Map<String, Object> body, String checksum, Integer restoredFrom,
                          String author, String reason, Instant effectiveAt, Instant createdAt) {
    }

    /** @param expectedVersion latest version read by the author, 0 if none: avoids overwriting the work of someone else */
    public record Change(Level level, String target, Map<String, Object> body, int expectedVersion, String reason, Instant effectiveAt) {
    }

    private record Key(String type, Level level, String target) {
    }

    private record Resolved(String type, String environment, Place place) {
    }

    private record State(Set<Long> ids, Map<Key, Map<String, Object>> layers, Map<Resolved, Object> cache) {
    }

    private static final Logger LOG = LoggerFactory.getLogger(ConfigStore.class);
    private static final String NAME = "[A-Za-z0-9._:-]{1,100}";
    private static final String COUNTRY = "[A-Z]{2}";
    private static final int MAX_BODY = 1_000_000;

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final String environment;
    private final String country;
    private final Map<String, ConfigType<?>> types = new TreeMap<>();
    private final Map<String, Map<String, Object>> defaults = new HashMap<>();
    private volatile State state;

    public ConfigStore(JdbcClient jdbc, TransactionTemplate transaction, Clock clock, String environment, String country, Collection<ConfigType<?>> types) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.clock = clock;
        this.environment = environment;
        if (country == null || !country.matches(COUNTRY)) {
            throw new IllegalArgumentException("sanus.commons.country must be an ISO 3166-1 alpha-2 code, such as KE: " + country);
        }
        this.country = country;
        for (ConfigType<?> type : types) {
            if (this.types.put(type.name(), type) != null) {
                throw new IllegalArgumentException("Two configurations with the same name: " + type.name());
            }
            defaults.put(type.name(), yaml(type.defaults()));
            resolve(new Resolved(type.name(), environment, Place.country(country)), Map.of());
        }
    }

    public <T> T get(ConfigType<T> type, Place place) {
        return type.shape().cast(read(type.name(), place));
    }

    public Object read(String type, Place place) {
        known(type);
        State now = state;
        if (now == null) {
            refresh();
            now = state;
        }
        Map<Key, Map<String, Object>> layers = now.layers();
        // A tenant without its own settings shares the result of its country: memory follows the number of settings, not of tenants.
        Place full = new Place(countryOf(place), place.tenant(), place.entity());
        Place tenant = new Place(full.country(), full.tenant(), null);
        Place useful = full.entity() != null && layers.containsKey(entityKey(type, full)) ? full
                : full.tenant() != null && layers.containsKey(tenantKey(type, full)) ? tenant : Place.country(full.country());
        return now.cache().computeIfAbsent(new Resolved(type, environment, useful), k -> resolve(k, layers));
    }

    public String countryOf(Place place) {
        return place.country() == null ? country : place.country();
    }

    private static Key tenantKey(String type, Place place) {
        return new Key(type, Level.TENANT, place.country() + "/" + place.tenant());
    }

    private static Key entityKey(String type, Place place) {
        return new Key(type, Level.ENTITY, place.country() + "/" + place.tenant() + "/" + place.entity());
    }

    public Collection<ConfigType<?>> types() {
        return types.values();
    }

    public String environment() {
        return environment;
    }

    public List<Version> history(String type, Level level, String target) {
        known(type);
        return jdbc.sql("SELECT * FROM commons_config WHERE type = :type AND level = :level AND target = :target ORDER BY version DESC LIMIT 200")
                .param("type", type).param("level", level.name()).param("target", target(level, target)).query(ConfigStore::version).list();
    }

    public Version publish(String type, Change change, Actor actor) {
        return save(type, change, null, actor);
    }

    /** Publishes an old version again. History is never rewritten. */
    public Version restore(String type, Level level, String target, int version, int expectedVersion, String reason, Actor actor) {
        Version old = history(type, level, target).stream().filter(v -> v.version() == version).findFirst().orElse(null);
        require(old != null, Kind.NOT_FOUND, "Unknown version: " + version);
        return save(type, new Change(level, target, old.body(), expectedVersion, reason, null), version, actor);
    }

    /** Result for this place if the change were published. Nothing is saved. */
    public Object preview(String type, Change change, Place place) {
        known(type);
        Key key = new Key(type, change.level(), target(change.level(), change.target()));
        Map<Key, Map<String, Object>> layers = with(load().layers(), key, change.body());
        verify(type, layers);
        return resolve(new Resolved(type, change.level() == Level.ENVIRONMENT ? key.target() : environment, new Place(countryOf(place), place.tenant(), place.entity())), layers);
    }

    private Version save(String type, Change change, Integer restoredFrom, Actor actor) {
        known(type);
        Key key = new Key(type, change.level(), target(change.level(), change.target()));
        check(change.body() != null, "Missing content");
        check(change.reason() != null && !change.reason().isBlank() && change.reason().length() <= 500, "Reason required, at most 500 characters");
        String body = Json.STRICT.writeValueAsString(change.body());
        check(body.length() <= MAX_BODY, "Content too large");
        Version saved = transaction.execute(status -> {
            // One change at a time per type: the check covers every level.
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:type, 42))").param("type", type).query((rs, n) -> 0).single();
            int last = jdbc.sql("SELECT coalesce(max(version), 0) FROM commons_config WHERE type = :type AND level = :level AND target = :target")
                    .param("type", type).param("level", key.level().name()).param("target", key.target()).query(Integer.class).single();
            require(last == change.expectedVersion(), Kind.CONFLICT, "The latest version is " + last + ": read again, then retry");
            verify(type, with(load().layers(), key, change.body()));
            Instant now = clock.instant();
            Instant effective = change.effectiveAt() == null || change.effectiveAt().isBefore(now) ? now : change.effectiveAt();
            return jdbc.sql("""
                            INSERT INTO commons_config (type, level, target, version, body, checksum, restored_from, author, reason, effective_at, created_at)
                            VALUES (:type, :level, :target, :version, :body::json, :checksum, :restored, :author, :reason, :effective, :now) RETURNING *""")
                    .param("type", type).param("level", key.level().name()).param("target", key.target()).param("version", last + 1)
                    .param("body", body).param("checksum", Json.sha256(body)).param("restored", restoredFrom, java.sql.Types.INTEGER)
                    .param("author", actor.id()).param("reason", change.reason()).param("effective", Timestamp.from(effective))
                    .param("now", Timestamp.from(now)).query(ConfigStore::version).single();
        });
        refresh();
        return saved;
    }

    @EventListener(ApplicationStartedEvent.class)
    void started() {
        refresh();
    }

    @Scheduled(fixedDelayString = "${sanus.commons.config.refresh:10s}", initialDelayString = "${sanus.commons.config.refresh:10s}")
    void poll() {
        try {
            refresh();
        } catch (RuntimeException e) {
            LOG.error("Configuration not reloaded, the previous one stays in force: {}", e.toString());
        }
    }

    /** Picks up versions published by other instances, and those whose effective date has just passed. */
    public synchronized void refresh() {
        State loaded = load();
        if (state != null && state.ids().equals(loaded.ids())) {
            return;
        }
        types.keySet().forEach(type -> verify(type, loaded.layers()));
        state = loaded;
        LOG.info("Configuration in force: {} published levels", loaded.ids().size());
    }

    private State load() {
        List<Version> active = jdbc.sql("""
                        SELECT DISTINCT ON (type, level, target) * FROM commons_config
                        WHERE effective_at <= :now ORDER BY type, level, target, version DESC""")
                .param("now", Timestamp.from(clock.instant())).query(ConfigStore::version).list();
        Map<Key, Map<String, Object>> layers = new HashMap<>();
        active.forEach(v -> layers.put(new Key(v.type(), v.level(), v.target()), v.body()));
        return new State(active.stream().map(Version::id).collect(Collectors.toSet()), layers, new ConcurrentHashMap<>());
    }

    /** Checks the result of every existing level, for all known environments. */
    private void verify(String type, Map<Key, Map<String, Object>> layers) {
        Set<String> environments = new LinkedHashSet<>(List.of(environment));
        List<Place> places = new ArrayList<>(List.of(Place.country(country)));
        for (Key key : layers.keySet()) {
            if (key.type().equals(type)) {
                switch (key.level()) {
                    case GLOBAL -> {
                    }
                    case ENVIRONMENT -> environments.add(key.target());
                    case COUNTRY, TENANT, ENTITY -> {
                        String[] path = key.target().split("/");
                        places.add(new Place(path[0], path.length > 1 ? path[1] : null, path.length > 2 ? path[2] : null));
                    }
                }
            }
        }
        environments.forEach(e -> places.forEach(p -> resolve(new Resolved(type, e, p), layers)));
    }

    private Object resolve(Resolved key, Map<Key, Map<String, Object>> layers) {
        Map<String, Object> merged = defaults.get(key.type());
        merged = merge(merged, layers.get(new Key(key.type(), Level.GLOBAL, "")));
        merged = merge(merged, layers.get(new Key(key.type(), Level.ENVIRONMENT, key.environment())));
        merged = merge(merged, layers.get(new Key(key.type(), Level.COUNTRY, key.place().country())));
        merged = merge(merged, layers.get(tenantKey(key.type(), key.place())));
        merged = merge(merged, layers.get(entityKey(key.type(), key.place())));
        try {
            return Json.STRICT.convertValue(merged, types.get(key.type()).shape());
        } catch (RuntimeException e) {
            Throwable cause = e;
            while (cause.getCause() != null && cause.getCause() != cause) {
                cause = cause.getCause();
            }
            String where = java.util.stream.Stream.of(key.environment(), key.place().country(), key.place().tenant(), key.place().entity()).filter(java.util.Objects::nonNull)
                    .collect(Collectors.joining("/"));
            check(false, "Invalid configuration " + key.type() + " (" + where + "): " + String.valueOf(cause.getMessage()).lines().findFirst().orElse(""));
            throw e;
        }
    }

    /** RFC 7396. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> merge(Map<String, Object> base, Map<String, Object> patch) {
        if (patch == null) {
            return base;
        }
        Map<String, Object> merged = new LinkedHashMap<>(base);
        patch.forEach((name, value) -> {
            if (value == null) {
                merged.remove(name);
            } else if (value instanceof Map<?, ?> inner) {
                merged.put(name, merge(merged.get(name) instanceof Map<?, ?> old ? (Map<String, Object>) old : Map.of(), (Map<String, Object>) inner));
            } else {
                merged.put(name, value);
            }
        });
        return merged;
    }

    private static Map<Key, Map<String, Object>> with(Map<Key, Map<String, Object>> layers, Key key, Map<String, Object> body) {
        check(body != null, "Missing content");
        Map<Key, Map<String, Object>> changed = new HashMap<>(layers);
        changed.put(key, body);
        return changed;
    }

    private void known(String type) {
        require(types.containsKey(type), Kind.NOT_FOUND, "Unknown configuration: " + type);
    }

    private static String target(Level level, String target) {
        check(level != null, "Missing level");
        String value = target == null ? "" : target;
        check(value.matches(switch (level) {
            case GLOBAL -> "";
            case ENVIRONMENT -> NAME;
            case COUNTRY -> COUNTRY;
            case TENANT -> COUNTRY + "/" + NAME;
            case ENTITY -> COUNTRY + "/" + NAME + "/" + NAME;
        }), "Invalid target for level " + level);
        return value;
    }

    @SuppressWarnings("unchecked")
    private static Version version(ResultSet rs, int row) throws SQLException {
        return new Version(rs.getLong("id"), rs.getString("type"), Level.valueOf(rs.getString("level")), rs.getString("target"), rs.getInt("version"),
                Json.STRICT.readValue(rs.getString("body"), Map.class), rs.getString("checksum"), rs.getObject("restored_from", Integer.class),
                rs.getString("author"), rs.getString("reason"), rs.getTimestamp("effective_at").toInstant(), rs.getTimestamp("created_at").toInstant());
    }

    private static Map<String, Object> yaml(String resource) {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        try (var in = new ClassPathResource(resource).getInputStream()) {
            Object content = new Yaml(new SafeConstructor(options)).load(in);
            return content == null ? Map.of() : texts(resource, content);
        } catch (IOException e) {
            throw new UncheckedIOException("Unreadable shipped configuration: " + resource, e);
        }
    }

    /** YAML reads {@code NO} or {@code 01} as a boolean or a number, so an unquoted code is rejected. */
    private static Map<String, Object> texts(String resource, Object content) {
        if (!(content instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("Object expected in " + resource);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        map.forEach((name, value) -> {
            if (!(name instanceof String text)) {
                throw new IllegalArgumentException("Put quotes around " + name + " in " + resource);
            }
            result.put(text, nested(resource, value));
        });
        return result;
    }

    private static Object nested(String resource, Object value) {
        return value instanceof Map<?, ?> ? texts(resource, value) : value instanceof List<?> list ? list.stream().map(v -> nested(resource, v)).toList() : value;
    }
}
