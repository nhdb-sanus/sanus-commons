package com.i4u.synthi_ai.sanus.commons;

import com.i4u.synthi_ai.sanus.commons.config.ConfigStore;
import com.i4u.synthi_ai.sanus.commons.config.ConfigStore.Change;
import com.i4u.synthi_ai.sanus.commons.config.ConfigStore.Level;
import com.i4u.synthi_ai.sanus.commons.config.Features;
import com.i4u.synthi_ai.sanus.commons.config.Place;
import com.i4u.synthi_ai.sanus.commons.error.PlatformException;
import com.i4u.synthi_ai.sanus.commons.flow.Flow.Attempt;
import com.i4u.synthi_ai.sanus.commons.model.Forms;
import com.i4u.synthi_ai.sanus.commons.outbox.Idempotency;
import com.i4u.synthi_ai.sanus.commons.outbox.Outbox;
import com.i4u.synthi_ai.sanus.commons.record.RecordMeta;
import com.i4u.synthi_ai.sanus.commons.record.RecordMeta.Compliance;
import com.i4u.synthi_ai.sanus.commons.record.RecordMeta.DataClass;
import com.i4u.synthi_ai.sanus.commons.record.RecordMeta.Ownership;
import com.i4u.synthi_ai.sanus.commons.record.RecordMeta.Visibility;
import com.i4u.synthi_ai.sanus.commons.record.RecordStore;
import com.i4u.synthi_ai.sanus.commons.security.Actor;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static com.i4u.synthi_ai.sanus.commons.SampleApplication.TEMPLATES;
import static com.i4u.synthi_ai.sanus.commons.SampleApplication.TRUST;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(classes = SampleApplication.class)
@AutoConfigureMockMvc
class CommonsIntegrationTest {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    private static final Actor ADMIN = new Actor("admin", null, null, "ORG-1", null, null, "moh", Set.of("PLATFORM_ADMIN"), "corr-1");

    @Autowired
    ConfigStore config;
    @Autowired
    Features features;
    @Autowired
    RecordStore records;
    @Autowired
    Outbox outbox;
    @Autowired
    Idempotency idempotency;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    MockMvc http;
    @MockitoBean
    KafkaTemplate<String, String> kafka;
    TransactionTemplate transaction;

    @BeforeEach
    void clean(@Autowired PlatformTransactionManager manager) {
        transaction = new TransactionTemplate(manager);
        jdbc.sql("TRUNCATE commons_config, commons_record, commons_revision, commons_outbox, commons_idempotency").update();
        config.refresh();
    }

    private ConfigStore.Version publish(String type, Level level, String target, Map<String, Object> body, int expected) {
        return config.publish(type, new Change(level, target, body, expected, "test", null), ADMIN);
    }

    // --- configuration

    @Test
    void readsTheMostPreciseValue() {
        assertThat(config.get(TRUST, Place.COMMON).minimumLevel()).isEqualTo(2);
        publish("trust", Level.GLOBAL, "", Map.of("minimumLevel", 3), 0);
        publish("trust", Level.ENVIRONMENT, "test", Map.of("minimumLevel", 4), 0);
        publish("trust", Level.ENVIRONMENT, "production", Map.of("minimumLevel", 9), 0);
        publish("trust", Level.COUNTRY, "KE", Map.of("minimumLevel", 7), 0);
        publish("trust", Level.TENANT, "CM/moh", Map.of("minimumLevel", 5), 0);
        publish("trust", Level.ENTITY, "CM/moh/ORG-1", Map.of("minimumLevel", 6), 0);
        assertThat(config.get(TRUST, Place.COMMON).minimumLevel()).isEqualTo(4);
        assertThat(config.get(TRUST, new Place(null, "moh", "ORG-2")).minimumLevel()).isEqualTo(5);
        assertThat(config.get(TRUST, new Place("CM", "moh", "ORG-1")).minimumLevel()).isEqualTo(6);
        assertThat(config.get(TRUST, new Place("KE", "moh", "ORG-1")).minimumLevel()).isEqualTo(7);
        assertThat(config.get(TRUST, Place.country("RW")).minimumLevel()).isEqualTo(4);
        assertThat(config.get(TRUST, new Place("CM", "moh", "ORG-1")).flow().states()).hasSize(4);
    }

    @Test
    void refusesWhatWouldBreakAnyLevel() {
        assertThatThrownBy(() -> publish("trust", Level.GLOBAL, "", Map.of("minimumLevell", 3), 0)).hasMessageContaining("minimumLevell");
        assertThatThrownBy(() -> publish("trust", Level.TENANT, "CM/moh", Map.of("minimumLevel", 0), 0)).hasMessageContaining("too low");
        publish("trust", Level.TENANT, "CM/moh", Map.of("catalog", Map.of("attributes", Map.of("CREDENTIAL", Map.of("job", Map.of("type", "CODE", "vocabulary", "occupation"))))), 0);
        Map<String, Object> withoutList = new java.util.HashMap<>();
        withoutList.put("occupation", null);
        assertThatThrownBy(() -> publish("trust", Level.GLOBAL, "", Map.of("catalog", Map.of("vocabularies", withoutList)), 0)).hasMessageContaining("occupation");
        assertThat(config.history("trust", Level.GLOBAL, "")).isEmpty();
    }

    @Test
    void keepsEveryVersionAndRestores() {
        publish("trust", Level.GLOBAL, "", Map.of("minimumLevel", 3), 0);
        publish("trust", Level.GLOBAL, "", Map.of("minimumLevel", 7), 1);
        assertThatThrownBy(() -> publish("trust", Level.GLOBAL, "", Map.of("minimumLevel", 8), 1)).hasMessageContaining("latest version is 2");
        assertThat(config.restore("trust", Level.GLOBAL, "", 1, 2, "rollback", ADMIN).restoredFrom()).isEqualTo(1);
        assertThat(config.get(TRUST, Place.COMMON).minimumLevel()).isEqualTo(3);
        assertThat(config.history("trust", Level.GLOBAL, "")).extracting(ConfigStore.Version::version).containsExactly(3, 2, 1);
    }

    @Test
    void appliesALaterVersionOnlyWhenDue() {
        config.publish("trust", new Change(Level.GLOBAL, "", Map.of("minimumLevel", 8), 0, "test", Instant.now().plusSeconds(3600)), ADMIN);
        assertThat(config.get(TRUST, Place.COMMON).minimumLevel()).isEqualTo(2);
        jdbc.sql("UPDATE commons_config SET effective_at = now() - interval '1 minute'").update();
        config.refresh();
        assertThat(config.get(TRUST, Place.COMMON).minimumLevel()).isEqualTo(8);
    }

    @Test
    void turnsAFeatureOnForAPartOfTheCallers() {
        assertThat(features.on("new-portal", ADMIN)).isFalse();
        publish("features", Level.TENANT, "CM/moh", Map.of("flags", Map.of("new-portal", Map.of("enabled", true, "percentage", 30))), 0);
        long on = java.util.stream.IntStream.range(0, 2000).filter(i -> features.on("new-portal", new Actor("u" + i, null, null, null, null, null, "moh", null, null))).count();
        assertThat(on).isBetween(500L, 700L);
        assertThat(features.on("new-portal", new Actor("u1", null, null, null, null, "KE", "moh", null, null))).isFalse();
    }

    @Test
    void administersOnlyTheCallersTenant() throws Exception {
        String change = "{\"level\":\"TENANT\",\"target\":\"%s\",\"body\":{\"minimumLevel\":5},\"expectedVersion\":0,\"reason\":\"test\"}";
        http.perform(post("/api/v1/configurations/trust/versions").contentType(MediaType.APPLICATION_JSON).content(change.formatted("CM/moh")).with(as("TENANT_ADMIN")).with(csrf()))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.version").value(1)).andExpect(jsonPath("$.author").value("u1"));
        http.perform(post("/api/v1/configurations/trust/versions").contentType(MediaType.APPLICATION_JSON).content(change.formatted("KE/moh")).with(as("TENANT_ADMIN")).with(csrf()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.type").value("urn:sample-service:error:forbidden"));
        http.perform(get("/api/v1/configurations/trust?tenant=moh").with(as("TENANT_ADMIN"))).andExpect(status().isOk()).andExpect(jsonPath("$.minimumLevel").value(5));
        http.perform(get("/api/v1/configurations/trust").with(as("TENANT_ADMIN"))).andExpect(status().isForbidden());
        http.perform(get("/api/v1/configurations/trust?tenant=moh").with(as("NURSE"))).andExpect(status().isForbidden());
        http.perform(get("/api/v1/configurations/trust?country=KE&tenant=moh").with(as("TENANT_ADMIN"))).andExpect(status().isForbidden());
        http.perform(get("/api/v1/configurations/nothing").with(as("PLATFORM_ADMIN"))).andExpect(status().isNotFound());
    }

    @Test
    void showsAMessageBeforePublishingIt() throws Exception {
        String request = """
                {"change":{"level":"GLOBAL","target":"","body":{"templates":{"licence-expiring":{"texts":{"en":{"title":"T","body":"Dear {{name}}"}}}}},"expectedVersion":0,"reason":"test"}}""";
        http.perform(post("/api/v1/configurations/templates/preview").contentType(MediaType.APPLICATION_JSON).content(request).with(as("PLATFORM_ADMIN")).with(csrf()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.licence-expiring.en.body").value("Dear Awa"))
                .andExpect(jsonPath("$.licence-expiring.en-KE.body").value("Hello Awa, your KMPDC licence expires on 2027-01-31."));
        assertThat(config.history("templates", Level.GLOBAL, "")).isEmpty();
        assertThat(config.get(TEMPLATES, Place.COMMON).render("licence-expiring", "en-CM", Map.of("name", "Jo", "number", "7", "date", "2027-02-01")).title()).isEqualTo("Licence 7");
    }

    @Test
    void runsTheDeliveredExamples() {
        var trust = config.get(TRUST, Place.COMMON);
        Actor council = new Actor("c1", null, null, null, null, null, null, Set.of("MEDICAL_COUNCIL"), null);
        Map<String, Object> licence = Map.of("credential", Map.of("type", "MEDICAL_LICENSE", "expired", false));
        assertThat(trust.flow().fire("PENDING", "VERIFY", new Attempt(council, null, "c2", licence)).effects()).containsExactly("ISSUE_NPI");
        Map<String, Object> diploma = Map.of("credential", Map.of("type", "DIPLOMA", "expired", false));
        assertThatThrownBy(() -> trust.flow().fire("PENDING", "VERIFY", new Attempt(council, null, "c2", diploma))).hasMessage("The credential must be a licence in force");

        var catalog = trust.catalog();
        assertThat(catalog.accept("CREDENTIAL", Map.of("occupation", "2211", "languages", List.of("en", "swa")))).containsEntry("weeklyHours", 40);
        assertThatThrownBy(() -> catalog.accept("CREDENTIAL", Map.of("occupation", "9998"))).hasMessageContaining("Unknown code");
        assertThatThrownBy(() -> catalog.accept("CREDENTIAL", Map.of())).hasMessageContaining("Required");
        assertThat(catalog.visible("CREDENTIAL", Map.of("councilNote", "x", "occupation", "2211"), Set.of("NURSE"))).containsOnlyKeys("occupation");
        assertThat(Forms.schema(catalog, "CREDENTIAL", "en", Set.of()).toString()).contains("Generalist medical practitioner", "maximum=80").doesNotContain("9998", "councilNote");
    }

    // --- metadata

    @Test
    void keepsASealedHistory() {
        UUID id = RecordStore.newId();
        assertThat(id.version()).isEqualTo(7);
        var meta = new RecordMeta("REF-1", null, "PENDING", null, null, null, new Ownership("u1", "ORG-1", null, "cm", Visibility.ORGANIZATION, null, null), null, null, null,
                new Compliance(DataClass.PERSONAL, "PUBLIC_INTEREST", null, null, null, Instant.now().minusSeconds(5), false, null, "CM"), null, null, Map.of("a", 1), null);
        transaction.executeWithoutResult(s -> records.create("PRACTITIONER", id, meta, Map.of("name", "Awa"), "registration", ADMIN));
        var changed = transaction.execute(s -> records.change("PRACTITIONER", id, 1, "VERIFIED", meta.withStatus("VERIFIED"), Map.of("name", "Awa"), null, ADMIN));
        assertThat(changed.etag()).isEqualTo("\"2\"");
        assertThat(changed.meta().ownership().visibility()).isEqualTo(Visibility.ORGANIZATION);
        assertThatThrownBy(() -> transaction.execute(s -> records.change("PRACTITIONER", id, 1, "X", meta, null, null, ADMIN))).hasMessageContaining("someone else");
        transaction.executeWithoutResult(s -> records.delete("PRACTITIONER", id, 2, null, "duplicate", ADMIN));
        assertThatThrownBy(() -> transaction.execute(s -> records.change("PRACTITIONER", id, 3, "X", meta, null, null, ADMIN))).hasMessageContaining("deleted");
        assertThat(records.history("PRACTITIONER", id)).extracting(RecordStore.Revision::statusTo).containsExactly("PENDING", "VERIFIED", "VERIFIED");
        assertThat(records.firstBroken("PRACTITIONER", id)).isZero();

        assertThat(records.due("PRACTITIONER", 10)).containsExactly(id);
        transaction.executeWithoutResult(s -> records.purge("PRACTITIONER", id, "end of retention", ADMIN));
        assertThat(records.due("PRACTITIONER", 10)).isEmpty();
        assertThat(records.history("PRACTITIONER", id)).allMatch(r -> r.body() == null);
        assertThat(records.find("PRACTITIONER", id).meta().attributes()).isEmpty();
        assertThat(records.firstBroken("PRACTITIONER", id)).isZero();

        jdbc.sql("UPDATE commons_revision SET actor = 'other' WHERE revision = 2").update();
        assertThat(records.firstBroken("PRACTITIONER", id)).isEqualTo(2);
    }

    @Test
    void neverErasesAFrozenRecord() {
        UUID id = RecordStore.newId();
        var frozen = RecordMeta.of("ACTIVE", null, new Compliance(null, null, null, null, null, Instant.now().minusSeconds(5), true, "inquiry", null));
        transaction.executeWithoutResult(s -> records.create("PRACTITIONER", id, frozen, null, null, ADMIN));
        assertThat(records.due("PRACTITIONER", 10)).isEmpty();
        assertThatThrownBy(() -> transaction.executeWithoutResult(s -> records.purge("PRACTITIONER", id, "end", ADMIN))).hasMessageContaining("legal hold");
    }

    @Test
    void demandsTheTransactionOfTheChange() {
        assertThatThrownBy(() -> records.create("X", RecordStore.newId(), RecordMeta.of(null, null, null), null, null, ADMIN)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> outbox.append(UUID.randomUUID(), "t", "k", "T", Map.of(), ADMIN)).isInstanceOf(IllegalTransactionStateException.class);
    }

    // --- events

    @Test
    void aRefusedEventOnlyHoldsItsOwnKey() {
        List<String> sent = new ArrayList<>();
        AtomicInteger refusals = new AtomicInteger(1);
        given(kafka.send(any(ProducerRecord.class))).willAnswer(call -> {
            ProducerRecord<String, String> message = call.getArgument(0);
            if (message.value().contains("bad") && refusals.getAndDecrement() > 0) {
                return CompletableFuture.failedFuture(new IllegalStateException("too large"));
            }
            sent.add(message.value());
            return CompletableFuture.completedFuture(null);
        });
        transaction.executeWithoutResult(s -> {
            for (String[] e : new String[][]{{"k1", "a1"}, {"k2", "bad"}, {"k2", "b2"}, {"k1", "a2"}}) {
                outbox.append(UUID.randomUUID(), "topic", e[0], "T", Map.of("v", e[1]), ADMIN);
            }
        });
        outbox.relay();
        outbox.relay();
        assertThat(sent).containsExactly("{\"v\":\"a1\"}", "{\"v\":\"a2\"}");
        assertThat(outbox.backlog().pending()).isEqualTo(2);
        assertThat(outbox.backlog().failing()).isEqualTo(1);
        jdbc.sql("UPDATE commons_outbox SET next_attempt_at = now() - interval '1 second'").update();
        outbox.relay();
        assertThat(sent.subList(2, 4)).containsExactly("{\"v\":\"bad\"}", "{\"v\":\"b2\"}");
        assertThat(outbox.backlog().pending()).isZero();
    }

    @Test
    void answersARepeatedRequestOnce() {
        AtomicInteger done = new AtomicInteger();
        record Answer(int number) {
        }
        assertThat(idempotency.once("enroll:u1", "key-00001", Map.of("a", 1), Answer.class, () -> new Answer(done.incrementAndGet())).number()).isEqualTo(1);
        assertThat(idempotency.once("enroll:u1", "key-00001", Map.of("a", 1), Answer.class, () -> new Answer(done.incrementAndGet())).number()).isEqualTo(1);
        assertThatThrownBy(() -> idempotency.once("enroll:u1", "key-00001", Map.of("a", 2), Answer.class, () -> new Answer(0))).hasMessageContaining("another request");
        assertThatThrownBy(() -> idempotency.once("enroll:u1", "key-00002", Map.of(), Answer.class, () -> {
            throw new PlatformException(PlatformException.Kind.CONFLICT, "failure");
        })).hasMessage("failure");
        assertThat(idempotency.once("enroll:u1", "key-00002", Map.of(), Answer.class, () -> new Answer(done.incrementAndGet())).number()).isEqualTo(2);
        assertThat(transaction.<Boolean>execute(s -> idempotency.firstTime("c", "e1"))).isTrue();
        assertThat(transaction.<Boolean>execute(s -> idempotency.firstTime("c", "e1"))).isFalse();
    }

    private static JwtRequestPostProcessor as(String role) {
        return jwt().jwt(j -> j.subject("u1").claim("tenant_id", "moh").claim("realm_access", Map.of("roles", List.of(role))));
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor csrf() {
        return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf();
    }
}
