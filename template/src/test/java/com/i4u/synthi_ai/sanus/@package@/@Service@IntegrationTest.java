package com.i4u.synthi_ai.sanus.@package@;

import com.i4u.synthi_ai.sanus.commons.config.ConfigStore;
import com.i4u.synthi_ai.sanus.commons.config.ConfigStore.Change;
import com.i4u.synthi_ai.sanus.commons.config.ConfigStore.Level;
import com.i4u.synthi_ai.sanus.commons.security.Actor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"DB_PASSWORD=unused", "SANUS_COUNTRY=KE", "sanus.commons.outbox.poll=1h", "spring.cloud.config.enabled=false"})
@AutoConfigureMockMvc
class @Service@IntegrationTest {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    private static final String PATH = "/api/v1/@path@";

    @Autowired
    MockMvc http;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    ConfigStore config;

    @Test
    void followsTheWholeLife() throws Exception {
        String id = create("life-0001", "{\"label\":\"One\"}");
        assertThat(create("life-0001", "{\"label\":\"One\"}")).isEqualTo(id);
        http.perform(move(id, 1, "ACTIVATE", null).with(as("u1", "ORG_ADMIN", "ORG-1"))).andExpect(status().isForbidden());
        http.perform(move(id, 1, "ACTIVATE", null).with(as("admin", "PLATFORM_ADMIN", null))).andExpect(status().isOk())
                .andExpect(header().string("ETag", "\"2\"")).andExpect(jsonPath("$.status").value("ACTIVE"));
        http.perform(move(id, 1, "SUSPEND", "audit").with(as("admin", "PLATFORM_ADMIN", null))).andExpect(status().isConflict());
        http.perform(move(id, 2, "SUSPEND", null).with(as("admin", "PLATFORM_ADMIN", null))).andExpect(status().isUnprocessableContent());
        http.perform(get(PATH + "/" + id + "/history").with(as("audit", "AUDITOR", null))).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
        assertThat(jdbc.sql("SELECT event_type FROM commons_outbox WHERE message_key = :id ORDER BY sequence").param("id", id).query(String.class).list())
                .containsExactly("CREATED", "ACTIVATE");
        assertThat(jdbc.sql("SELECT payload FROM commons_outbox WHERE message_key = :id LIMIT 1").param("id", id).query(String.class).single()).doesNotContain("One");
    }

    @Test
    void hidesWhatBelongsToAnother() throws Exception {
        String id = create("hide-0001", "{\"label\":\"Private\"}");
        http.perform(get(PATH + "/" + id).with(as("u2", "ORG_ADMIN", "ORG-2"))).andExpect(status().isNotFound());
        http.perform(get(PATH).with(as("u2", "ORG_ADMIN", "ORG-2"))).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        http.perform(get(PATH + "/" + id)).andExpect(status().isUnauthorized());
        http.perform(post(PATH).header("Idempotency-Key", "hide-0002").contentType(MediaType.APPLICATION_JSON).content("{\"label\":\"x\"}").with(as("u3", "NURSE", "ORG-1")))
                .andExpect(status().isForbidden());
    }

    @Test
    void acceptsAFieldAddedByOneTenant() throws Exception {
        config.publish("@element@", new Change(Level.TENANT, "KE/moh", Map.of("catalog", Map.of("attributes", Map.of("@ELEMENT@", Map.of("region", Map.of("type", "TEXT"))))), 0, "test", null),
                Actor.SYSTEM);
        http.perform(get(PATH + "/" + create("field-001", "{\"label\":\"A\",\"attributes\":{\"region\":\"Nairobi\"}}")).with(as("u1", "ORG_ADMIN", "ORG-1")))
                .andExpect(jsonPath("$.attributes.region").value("Nairobi"));
        http.perform(post(PATH).header("Idempotency-Key", "field-002").contentType(MediaType.APPLICATION_JSON).content("{\"label\":\"A\",\"attributes\":{\"other\":1}}")
                .with(as("u1", "ORG_ADMIN", "ORG-1"))).andExpect(status().isUnprocessableContent());
    }

    private String create(String key, String body) throws Exception {
        String answer = http.perform(post(PATH).header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(body).with(as("u1", "ORG_ADMIN", "ORG-1")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT")).andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(answer, "$.id");
    }

    private static MockHttpServletRequestBuilder move(String id, int revision, String event, String reason) {
        return post(PATH + "/" + id + "/transitions").header("If-Match", "\"" + revision + "\"").contentType(MediaType.APPLICATION_JSON)
                .content("{\"event\":\"" + event + "\",\"reason\":" + (reason == null ? null : "\"" + reason + "\"") + "}");
    }

    private static JwtRequestPostProcessor as(String id, String role, String organization) {
        return jwt().jwt(j -> {
            j.subject(id).claim("tenant_id", "moh").claim("realm_access", Map.of("roles", List.of(role)));
            if (organization != null) {
                j.claim("organization_oid", organization);
            }
        });
    }
}
