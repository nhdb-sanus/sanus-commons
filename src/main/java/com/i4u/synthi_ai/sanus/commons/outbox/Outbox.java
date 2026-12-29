package com.i4u.synthi_ai.sanus.commons.outbox;

import com.i4u.synthi_ai.sanus.commons.security.Actor;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Transactional outbox: the event is stored with the change, then sent. At-least-once delivery, in order for a given key.
 * A refused event holds back the next ones of its key, never those of others.
 */
public class Outbox {

    /** Age of the oldest pending event: the measure to watch. */
    public record Backlog(long pending, long failing, Duration oldest) {
    }

    private record Pending(long sequence, UUID eventId, String topic, String messageKey, String eventType, String correlationId, String payload, int attempts) {
    }

    private static final Logger LOG = LoggerFactory.getLogger(Outbox.class);
    private static final long LOCK = 7305_0001L;
    private static final int MAX_ROUNDS = 100;
    private static final Duration WAIT = Duration.ofSeconds(15);
    private static final int MAX_DELAY_SECONDS = 60;

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;
    private final Clock clock;
    private final int batch;
    private final Duration retention;

    public Outbox(JdbcClient jdbc, TransactionTemplate transaction, KafkaTemplate<String, String> kafka, JsonMapper json, Clock clock, int batch, Duration retention) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.kafka = kafka;
        this.json = json;
        this.clock = clock;
        this.batch = batch;
        this.retention = retention;
    }

    /**
     * Call it in the transaction of the change.
     *
     * @param eventId identifier also present in {@code payload}: consumers use it to drop duplicates
     * @param key     what must stay in order, usually the element identifier; never personal data
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(UUID eventId, String topic, String key, String type, Object payload, Actor actor) {
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.sql("""
                        INSERT INTO commons_outbox (event_id, topic, message_key, event_type, correlation_id, payload, created_at, next_attempt_at)
                        VALUES (:id, :topic, :key, :type, :correlation, :payload, :now, :now)""")
                .param("id", eventId).param("topic", topic).param("key", key).param("type", type).param("correlation", actor.correlationId(), Types.VARCHAR)
                .param("payload", json.writeValueAsString(payload)).param("now", now).update();
    }

    @Scheduled(fixedDelayString = "${sanus.commons.outbox.poll:1s}")
    public void relay() {
        for (int round = 0; round < MAX_ROUNDS && Boolean.TRUE.equals(transaction.execute(s -> sendRound())); round++) {
            // The next round takes the next event of each key.
        }
    }

    /** @return true if there may be more events to send now */
    private boolean sendRound() {
        if (!jdbc.sql("SELECT pg_try_advisory_xact_lock(:lock)").param("lock", LOCK).query(Boolean.class).single()) {
            return false;
        }
        Instant started = clock.instant();
        List<Pending> events = jdbc.sql("""
                        SELECT sequence, event_id, topic, message_key, event_type, correlation_id, payload, attempts
                        FROM (SELECT DISTINCT ON (topic, message_key) * FROM commons_outbox WHERE published_at IS NULL ORDER BY topic, message_key, sequence) first
                        WHERE next_attempt_at <= :now ORDER BY sequence LIMIT :limit""")
                .param("now", Timestamp.from(started)).param("limit", batch).query(Pending.class).list();
        long deadline = System.nanoTime() + WAIT.toNanos();
        Map<Pending, CompletableFuture<?>> sends = new LinkedHashMap<>();
        for (Pending e : events) {
            if (System.nanoTime() > deadline) {
                break;
            }
            sends.put(e, send(e));
        }
        List<Long> published = new ArrayList<>();
        for (var sent : sends.entrySet()) {
            try {
                sent.getValue().get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                published.add(sent.getKey().sequence());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                postpone(sent.getKey(), e.getCause() == null ? e : e.getCause());
            }
        }
        if (!published.isEmpty()) {
            jdbc.sql("UPDATE commons_outbox SET published_at = :now, last_error = NULL WHERE sequence IN (:sequences)")
                    .param("now", Timestamp.from(clock.instant())).param("sequences", published).update();
        }
        return !published.isEmpty() && published.size() == events.size();
    }

    private CompletableFuture<?> send(Pending e) {
        var message = new ProducerRecord<>(e.topic(), e.messageKey(), e.payload());
        header(message, "eventId", e.eventId().toString());
        header(message, "eventType", e.eventType());
        header(message, "correlationId", e.correlationId());
        try {
            return kafka.send(message);
        } catch (RuntimeException refused) {
            return CompletableFuture.failedFuture(refused);
        }
    }

    private static void header(ProducerRecord<String, String> message, String name, String value) {
        if (value != null) {
            message.headers().add(name, value.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void postpone(Pending e, Throwable error) {
        int delay = Math.min(MAX_DELAY_SECONDS, 1 << Math.min(e.attempts(), 6));
        String text = error.toString();
        LOG.warn("Event {} ({}) not sent, attempt {}, retry in {} s: {}", e.eventId(), e.eventType(), e.attempts() + 1, delay, text);
        jdbc.sql("UPDATE commons_outbox SET attempts = attempts + 1, next_attempt_at = :next, last_error = :error WHERE sequence = :sequence")
                .param("next", Timestamp.from(clock.instant().plusSeconds(delay))).param("error", text.substring(0, Math.min(500, text.length())))
                .param("sequence", e.sequence()).update();
    }

    @Scheduled(fixedDelayString = "${sanus.commons.outbox.cleanup:1h}", initialDelayString = "${sanus.commons.outbox.cleanup:1h}")
    public void clean() {
        jdbc.sql("DELETE FROM commons_outbox WHERE published_at < :limit").param("limit", Timestamp.from(clock.instant().minus(retention))).update();
    }

    public Backlog backlog() {
        return jdbc.sql("SELECT count(*) AS pending, count(*) FILTER (WHERE attempts > 0) AS failing, min(created_at) AS oldest FROM commons_outbox WHERE published_at IS NULL")
                .query((rs, n) -> new Backlog(rs.getLong("pending"), rs.getLong("failing"), rs.getTimestamp("oldest") == null ? Duration.ZERO
                        : Duration.between(rs.getTimestamp("oldest").toInstant(), clock.instant()))).single();
    }
}
