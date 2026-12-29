package com.i4u.synthi_ai.sanus.commons.record;

import com.fasterxml.uuid.Generators;
import com.fasterxml.uuid.impl.TimeBasedEpochGenerator;
import com.i4u.synthi_ai.sanus.commons.error.PlatformException.Kind;
import com.i4u.synthi_ai.sanus.commons.model.Json;
import com.i4u.synthi_ai.sanus.commons.security.Actor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.i4u.synthi_ai.sanus.commons.error.PlatformException.check;
import static com.i4u.synthi_ai.sanus.commons.error.PlatformException.require;

/**
 * Metadata and history of an element, next to its business table. Call it in the transaction that writes the element:
 * both succeed or fail together. Works with JPA and with JDBC.
 */
public class RecordStore {

    /** One metadata row. {@code revision} is the ETag. */
    public record Stored(String element, UUID id, int revision, RecordMeta meta, Instant createdAt, String createdBy, Instant updatedAt, String updatedBy,
                         Instant deletedAt, String deletedBy, String deletedReason) {

        public String etag() {
            return "\"" + revision + "\"";
        }
    }

    /** {@code body} is null once the element has been purged. */
    public record Revision(int revision, String action, String statusFrom, String statusTo, String actor, String reason, String correlationId, Instant at,
                           String body, String bodyChecksum, String checksum) {
    }

    private record Body(RecordMeta meta, Object content) {
    }

    private static final TimeBasedEpochGenerator IDS = Generators.timeBasedEpochGenerator();
    private static final String GENESIS = "0".repeat(64);

    private final JdbcClient jdbc;
    private final Clock clock;

    public RecordStore(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** UUID version 7: identifiers follow time, so the index stays compact. */
    public static UUID newId() {
        return IDS.generate();
    }

    /** @param content state of the element, kept in the history */
    @Transactional(propagation = Propagation.MANDATORY)
    public Stored create(String element, UUID id, RecordMeta meta, Object content, String reason, Actor actor) {
        Instant now = now();
        int added = jdbc.sql("""
                        INSERT INTO commons_record (element, record_id, revision, reference, status, tenant_id, organization_oid, visibility, data_class,
                                                    created_at, created_by, updated_at, updated_by, purge_at, legal_hold, details)
                        VALUES (:element, :id, 1, :reference, :status, :tenant, :organization, :visibility, :dataClass, :now, :actor, :now, :actor, :purgeAt, :hold, :details::jsonb)
                        ON CONFLICT (element, record_id) DO NOTHING""")
                .params(columns(element, id, meta)).param("now", Timestamp.from(now)).param("actor", actor.id()).update();
        require(added == 1, Kind.CONFLICT, "Element already recorded");
        append(element, id, 1, "CREATED", null, meta, content, reason, actor, now);
        return find(element, id);
    }

    /** @param expectedRevision revision read by the caller; refused if the element has changed since */
    @Transactional(propagation = Propagation.MANDATORY)
    public Stored change(String element, UUID id, int expectedRevision, String action, RecordMeta meta, Object content, String reason, Actor actor) {
        Stored before = locked(element, id, expectedRevision);
        require(before.deletedAt() == null, Kind.CONFLICT, "Element deleted");
        Instant now = now();
        jdbc.sql("""
                        UPDATE commons_record SET revision = revision + 1, reference = :reference, status = :status, tenant_id = :tenant, organization_oid = :organization,
                               visibility = :visibility, data_class = :dataClass, purge_at = :purgeAt, legal_hold = :hold, details = :details::jsonb,
                               updated_at = :now, updated_by = :actor
                        WHERE element = :element AND record_id = :id""")
                .params(columns(element, id, meta)).param("now", Timestamp.from(now)).param("actor", actor.id()).update();
        append(element, id, expectedRevision + 1, action, before.meta().status(), meta, content, reason, actor, now);
        return find(element, id);
    }

    /** Logical deletion: the element and its history stay readable for audit. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Stored delete(String element, UUID id, int expectedRevision, Object content, String reason, Actor actor) {
        check(reason != null && !reason.isBlank(), "Reason required");
        Stored before = locked(element, id, expectedRevision);
        require(before.deletedAt() == null, Kind.CONFLICT, "Element already deleted");
        Instant now = now();
        jdbc.sql("""
                        UPDATE commons_record SET revision = revision + 1, deleted_at = :now, deleted_by = :actor, deleted_reason = :reason, updated_at = :now, updated_by = :actor
                        WHERE element = :element AND record_id = :id""")
                .param("now", Timestamp.from(now)).param("actor", actor.id()).param("reason", reason).param("element", element).param("id", id).update();
        append(element, id, expectedRevision + 1, "DELETED", before.meta().status(), before.meta(), content, reason, actor, now);
        return find(element, id);
    }

    /** Elements past their erasure date, legal holds excluded. The service erases its own tables, then calls {@link #purge}. */
    public List<UUID> due(String element, int limit) {
        return jdbc.sql("SELECT record_id FROM commons_record WHERE element = :element AND purge_at <= :now AND NOT legal_hold ORDER BY purge_at LIMIT :limit")
                .param("element", element).param("now", Timestamp.from(now())).param("limit", limit).query(UUID.class).list();
    }

    /** Erases content and metadata. Dates, authors, reasons and checksums remain. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void purge(String element, UUID id, String reason, Actor actor) {
        Stored before = locked(element, id, null);
        require(!before.meta().compliance().legalHold(), Kind.CONFLICT, "Element under legal hold: erasure forbidden");
        Instant now = now();
        RecordMeta nothing = RecordMeta.of("PURGED", null, null);
        jdbc.sql("""
                        UPDATE commons_record SET revision = revision + 1, status = 'PURGED', reference = NULL, details = :details::jsonb, purge_at = NULL,
                               deleted_at = coalesce(deleted_at, :now), deleted_by = coalesce(deleted_by, :actor), deleted_reason = coalesce(deleted_reason, :reason),
                               updated_at = :now, updated_by = :actor
                        WHERE element = :element AND record_id = :id""")
                .param("details", Json.STRICT.writeValueAsString(nothing)).param("now", Timestamp.from(now)).param("actor", actor.id()).param("reason", reason)
                .param("element", element).param("id", id).update();
        append(element, id, before.revision() + 1, "PURGED", before.meta().status(), nothing, null, reason, actor, now);
        jdbc.sql("UPDATE commons_revision SET body = NULL WHERE element = :element AND record_id = :id").param("element", element).param("id", id).update();
    }

    public Stored find(String element, UUID id) {
        return jdbc.sql("SELECT * FROM commons_record WHERE element = :element AND record_id = :id").param("element", element).param("id", id)
                .query(RecordStore::stored).optional().orElse(null);
    }

    public List<Revision> history(String element, UUID id) {
        return jdbc.sql("SELECT * FROM commons_revision WHERE element = :element AND record_id = :id ORDER BY revision").param("element", element).param("id", id)
                .query(RecordStore::revision).list();
    }

    /** @return first altered or missing revision, 0 if the history is intact */
    public int firstBroken(String element, UUID id) {
        String previous = GENESIS;
        int expected = 1;
        for (Revision r : history(element, id)) {
            boolean body = r.body() == null || Json.sha256(r.body()).equals(r.bodyChecksum());
            if (r.revision() != expected || !body || !seal(previous, element, id, r).equals(r.checksum())) {
                return expected;
            }
            previous = r.checksum();
            expected++;
        }
        Stored current = find(element, id);
        return current != null && current.revision() != expected - 1 ? expected : 0;
    }

    private Stored locked(String element, UUID id, Integer expectedRevision) {
        Stored before = jdbc.sql("SELECT * FROM commons_record WHERE element = :element AND record_id = :id FOR UPDATE").param("element", element).param("id", id)
                .query(RecordStore::stored).optional().orElse(null);
        require(before != null, Kind.NOT_FOUND, "Unknown element");
        require(expectedRevision == null || before.revision() == expectedRevision, Kind.CONFLICT, "Changed by someone else: read again, then retry");
        return before;
    }

    private void append(String element, UUID id, int revision, String action, String statusFrom, RecordMeta meta, Object content, String reason, Actor actor, Instant now) {
        String previous = revision == 1 ? GENESIS : jdbc.sql("SELECT checksum FROM commons_revision WHERE element = :element AND record_id = :id AND revision = :revision")
                .param("element", element).param("id", id).param("revision", revision - 1).query(String.class).single();
        String body = Json.STRICT.writeValueAsString(new Body(meta, content));
        var draft = new Revision(revision, action, statusFrom, meta.status(), actor.id(), reason, actor.correlationId(), now, body, Json.sha256(body), null);
        jdbc.sql("""
                        INSERT INTO commons_revision (element, record_id, revision, action, status_from, status_to, actor, reason, correlation_id, at, body, body_checksum, checksum)
                        VALUES (:element, :id, :revision, :action, :from, :to, :actor, :reason, :correlation, :at, :body::json, :bodyChecksum, :checksum)""")
                .param("element", element).param("id", id).param("revision", revision).param("action", action).param("from", statusFrom, Types.VARCHAR)
                .param("to", meta.status(), Types.VARCHAR).param("actor", actor.id()).param("reason", reason, Types.VARCHAR)
                .param("correlation", actor.correlationId(), Types.VARCHAR).param("at", Timestamp.from(now)).param("body", body)
                .param("bodyChecksum", draft.bodyChecksum()).param("checksum", seal(previous, element, id, draft)).update();
    }

    /** As JSON: a separator slipped into a reason cannot imitate another row. */
    private static String seal(String previous, String element, UUID id, Revision r) {
        return Json.sha256(Json.STRICT.writeValueAsString(java.util.Arrays.asList(previous, element, id, r.revision(), r.action(), r.statusFrom(), r.statusTo(), r.actor(),
                r.reason(), r.correlationId(), r.at().toString(), r.bodyChecksum())));
    }

    private static java.util.Map<String, Object> columns(String element, UUID id, RecordMeta m) {
        Objects.requireNonNull(element);
        var values = new java.util.HashMap<String, Object>();
        values.put("element", element);
        values.put("id", id);
        values.put("reference", m.reference());
        values.put("status", m.status());
        values.put("tenant", m.ownership().tenantId());
        values.put("organization", m.ownership().organizationOid());
        values.put("visibility", m.ownership().visibility().name());
        values.put("dataClass", m.compliance().dataClass().name());
        values.put("purgeAt", m.compliance().purgeAt() == null ? null : Timestamp.from(m.compliance().purgeAt()));
        values.put("hold", m.compliance().legalHold());
        values.put("details", Json.STRICT.writeValueAsString(m));
        return values;
    }

    /** PostgreSQL keeps microseconds: the sealed date must be the one read back. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private static Stored stored(ResultSet rs, int row) throws SQLException {
        return new Stored(rs.getString("element"), rs.getObject("record_id", UUID.class), rs.getInt("revision"), Json.STRICT.readValue(rs.getString("details"), RecordMeta.class),
                instant(rs, "created_at"), rs.getString("created_by"), instant(rs, "updated_at"), rs.getString("updated_by"), instant(rs, "deleted_at"),
                rs.getString("deleted_by"), rs.getString("deleted_reason"));
    }

    private static Revision revision(ResultSet rs, int row) throws SQLException {
        return new Revision(rs.getInt("revision"), rs.getString("action"), rs.getString("status_from"), rs.getString("status_to"), rs.getString("actor"), rs.getString("reason"),
                rs.getString("correlation_id"), instant(rs, "at"), rs.getString("body"), rs.getString("body_checksum"), rs.getString("checksum"));
    }
}
