package com.i4u.synthi_ai.sanus.commons.outbox;

import com.i4u.synthi_ai.sanus.commons.error.PlatformException.Kind;
import com.i4u.synthi_ai.sanus.commons.model.Json;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.function.Supplier;

import static com.i4u.synthi_ai.sanus.commons.error.PlatformException.check;
import static com.i4u.synthi_ai.sanus.commons.error.PlatformException.require;

/** A repeated request, after a network failure for example, runs once and gets the same answer. */
public class Idempotency {

    private final JdbcClient jdbc;
    private final Clock clock;
    private final Duration retention;

    public Idempotency(JdbcClient jdbc, Clock clock, Duration retention) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.retention = retention;
    }

    /**
     * A simultaneous repeat waits for the first one. If the work fails, nothing is remembered.
     *
     * @param scope   operation and caller, so that a key never reads the answer of someone else
     * @param request request content: the same key with other content is refused
     */
    @Transactional
    public <T> T once(String scope, String key, Object request, Class<T> type, Supplier<T> work) {
        check(key != null && key.matches("[A-Za-z0-9._:-]{8,200}"), "Invalid idempotency key: 8 to 200 letters, digits or . _ : -");
        String checksum = Json.sha256(Json.STRICT.writeValueAsString(request));
        if (reserve(scope, key, checksum)) {
            T result = work.get();
            jdbc.sql("UPDATE commons_idempotency SET response = :response::json WHERE scope = :scope AND key = :key")
                    .param("response", Json.STRICT.writeValueAsString(result)).param("scope", scope).param("key", key).update();
            return result;
        }
        record Previous(String requestChecksum, String response) {
        }
        Previous previous = jdbc.sql("SELECT request_checksum, response::text AS response FROM commons_idempotency WHERE scope = :scope AND key = :key")
                .param("scope", scope).param("key", key).query(Previous.class).single();
        require(previous.requestChecksum().equals(checksum), Kind.UNPROCESSABLE, "Idempotency key already used for another request");
        return Json.STRICT.readValue(previous.response(), type);
    }

    /** For a consumer: false if this event was already handled. Call it in the transaction of the handling. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean firstTime(String consumer, String eventId) {
        return reserve(consumer, eventId, Json.sha256(eventId));
    }

    private boolean reserve(String scope, String key, String checksum) {
        return jdbc.sql("INSERT INTO commons_idempotency (scope, key, request_checksum, created_at) VALUES (:scope, :key, :checksum, :now) ON CONFLICT DO NOTHING")
                .param("scope", scope).param("key", key).param("checksum", checksum).param("now", Timestamp.from(clock.instant())).update() == 1;
    }

    @Scheduled(fixedDelayString = "${sanus.commons.idempotency.cleanup:1h}", initialDelayString = "${sanus.commons.idempotency.cleanup:1h}")
    public void clean() {
        jdbc.sql("DELETE FROM commons_idempotency WHERE created_at < :limit").param("limit", Timestamp.from(clock.instant().minus(retention))).update();
    }
}
