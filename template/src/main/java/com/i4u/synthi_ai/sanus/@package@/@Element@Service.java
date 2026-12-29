package com.i4u.synthi_ai.sanus.@package@;

import com.i4u.synthi_ai.sanus.commons.config.ConfigStore;
import com.i4u.synthi_ai.sanus.commons.config.Place;
import com.i4u.synthi_ai.sanus.commons.error.PlatformException.Kind;
import com.i4u.synthi_ai.sanus.commons.flow.Flow.Attempt;
import com.i4u.synthi_ai.sanus.commons.outbox.Idempotency;
import com.i4u.synthi_ai.sanus.commons.outbox.Outbox;
import com.i4u.synthi_ai.sanus.commons.record.RecordMeta;
import com.i4u.synthi_ai.sanus.commons.record.RecordMeta.Compliance;
import com.i4u.synthi_ai.sanus.commons.record.RecordMeta.Ownership;
import com.i4u.synthi_ai.sanus.commons.record.RecordMeta.Provenance;
import com.i4u.synthi_ai.sanus.commons.record.RecordMeta.Visibility;
import com.i4u.synthi_ai.sanus.commons.record.RecordStore;
import com.i4u.synthi_ai.sanus.commons.record.RecordStore.Revision;
import com.i4u.synthi_ai.sanus.commons.record.RecordStore.Stored;
import com.i4u.synthi_ai.sanus.commons.security.Actor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.i4u.synthi_ai.sanus.commons.error.PlatformException.check;
import static com.i4u.synthi_ai.sanus.commons.error.PlatformException.require;
import static com.i4u.synthi_ai.sanus.@package@.@Element@Rules.ELEMENT;

@Service
class @Element@Service {

    /** {@code actions}: what the caller may try in this state. */
    record View(UUID id, String label, String status, String organizationOid, Map<String, Object> attributes, List<String> actions, int revision, Instant createdAt, String createdBy,
                Instant updatedAt, String updatedBy) {
    }

    /** No label and no field: the reader asks the API, which checks its rights. */
    record Changed(UUID eventId, String eventType, int schemaVersion, UUID id, String status, String organizationOid, int revision, String actorId, String correlationId, Instant occurredAt) {
    }

    record Creation(String label, Map<String, Object> attributes) {
    }

    private final JdbcClient jdbc;
    private final ConfigStore config;
    private final RecordStore records;
    private final Outbox outbox;
    private final Idempotency idempotency;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final String topic;

    @Element@Service(JdbcClient jdbc, ConfigStore config, RecordStore records, Outbox outbox, Idempotency idempotency, TransactionTemplate transaction, Clock clock,
                     @Value("${app.topics.changed}") String topic) {
        this.jdbc = jdbc;
        this.config = config;
        this.records = records;
        this.outbox = outbox;
        this.idempotency = idempotency;
        this.transaction = transaction;
        this.clock = clock;
        this.topic = topic;
    }

    View create(String key, Creation request, Actor actor) {
        @Element@Rules rules = rules(actor);
        writes(rules, actor);
        check(request.label() != null && !request.label().isBlank() && request.label().length() <= 200, "Label required, at most 200 characters");
        Map<String, Object> attributes = rules.catalog().accept(ELEMENT, request.attributes());
        UUID id = idempotency.once("create:" + actor.id(), key, request, UUID.class, () -> {
            UUID created = RecordStore.newId();
            jdbc.sql("INSERT INTO @element@ (id, label) VALUES (:id, :label)").param("id", created).param("label", request.label()).update();
            Instant purge = clock.instant().atZone(ZoneOffset.UTC).plusYears(rules.purgeYears()).toInstant();
            var meta = new RecordMeta(null, null, rules.flow().initial(), null, null, null,
                    new Ownership(actor.id(), actor.organizationOid(), actor.facilityId(), actor.tenantId(), Visibility.ORGANIZATION, null, null), null, null,
                    new Provenance("API", null, actor.organizationOid(), null, null, null, actor.correlationId(), null, null, null, null, null),
                    new Compliance(null, null, null, null, null, purge, false, null, null), null, null, attributes, null);
            publish("CREATED", records.create(ELEMENT, created, meta, request.label(), null, actor), actor);
            return created;
        });
        return read(id, actor);
    }

    View read(UUID id, Actor actor) {
        return view(visible(id, actor), rules(actor), actor);
    }

    /** Newest first. {@code before}: last identifier of the previous page. */
    List<View> list(String status, UUID before, int limit, Actor actor) {
        @Element@Rules rules = rules(actor);
        boolean all = actor.hasAny(rules.readers());
        require(all || actor.organizationOid() != null, Kind.FORBIDDEN, "Access denied");
        return jdbc.sql("""
                        SELECT record_id FROM commons_record WHERE element = :element AND deleted_at IS NULL
                          AND (:all OR organization_oid = :organization) AND (:status::text IS NULL OR status = :status) AND (:before::uuid IS NULL OR record_id < :before)
                        ORDER BY record_id DESC LIMIT :limit""")
                .param("element", ELEMENT).param("all", all).param("organization", actor.organizationOid(), java.sql.Types.VARCHAR).param("status", status, java.sql.Types.VARCHAR)
                .param("before", before, java.sql.Types.OTHER).param("limit", Math.clamp(limit, 1, 100)).query(UUID.class).list()
                .stream().map(id -> view(records.find(ELEMENT, id), rules, actor)).toList();
    }

    List<Revision> history(UUID id, Actor actor) {
        require(actor.hasAny(rules(actor).readers()), Kind.FORBIDDEN, "Access denied");
        visible(id, actor);
        return records.history(ELEMENT, id);
    }

    /** @param revision revision read by the caller */
    @Transactional
    public View fire(UUID id, String event, int revision, String reason, Actor actor) {
        @Element@Rules rules = rules(actor);
        Stored stored = visible(id, actor);
        String author = records.history(ELEMENT, id).getLast().actor();
        Map<String, Object> facts = Map.of("attributes", stored.meta().attributes(), "actor", Map.of("sameOrganization", actor.worksAt(stored.meta().ownership().organizationOid())));
        var transition = rules.flow().fire(stored.meta().status(), event, new Attempt(actor, reason, author, facts));
        Stored changed = records.change(ELEMENT, id, revision, event, stored.meta().withStatus(transition.to()), label(id), reason, actor);
        publish(event, changed, actor);
        return view(changed, rules, actor);
    }

    @Scheduled(cron = "${app.purge-cron}")
    void purge() {
        for (UUID id : records.due(ELEMENT, 500)) {
            transaction.executeWithoutResult(s -> {
                jdbc.sql("DELETE FROM @element@ WHERE id = :id").param("id", id).update();
                records.purge(ELEMENT, id, "End of retention", Actor.SYSTEM);
            });
        }
    }

    private void publish(String type, Stored s, Actor actor) {
        UUID eventId = RecordStore.newId();
        outbox.append(eventId, topic, s.id().toString(), type, new Changed(eventId, type, 1, s.id(), s.meta().status(), s.meta().ownership().organizationOid(), s.revision(),
                actor.id(), actor.correlationId(), clock.instant()), actor);
    }

    private Stored visible(UUID id, Actor actor) {
        Stored stored = records.find(ELEMENT, id);
        // Same answer for an absent element and one owned by someone else: do not reveal that it exists.
        require(stored != null && stored.deletedAt() == null && (actor.hasAny(rules(actor).readers()) || actor.worksAt(stored.meta().ownership().organizationOid())),
                Kind.NOT_FOUND, "Unknown element");
        return stored;
    }

    private static void writes(@Element@Rules rules, Actor actor) {
        require(actor.hasAny(rules.writers()) && actor.organizationOid() != null, Kind.FORBIDDEN, "Access denied");
    }

    private @Element@Rules rules(Actor actor) {
        return config.get(@Element@Rules.TYPE, Place.of(actor));
    }

    private String label(UUID id) {
        return jdbc.sql("SELECT label FROM @element@ WHERE id = :id").param("id", id).query(String.class).single();
    }

    private View view(Stored s, @Element@Rules rules, Actor actor) {
        RecordMeta m = s.meta();
        return new View(s.id(), label(s.id()), m.status(), m.ownership().organizationOid(), rules.catalog().visible(ELEMENT, m.attributes(), actor.roles()),
                rules.flow().events(m.status(), actor), s.revision(), s.createdAt(), s.createdBy(), s.updatedAt(), s.updatedBy());
    }
}
