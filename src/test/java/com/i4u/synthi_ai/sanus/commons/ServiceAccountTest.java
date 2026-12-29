package com.i4u.synthi_ai.sanus.commons;

import com.i4u.synthi_ai.sanus.commons.client.ServiceAccount;
import com.i4u.synthi_ai.sanus.commons.error.PlatformException;
import com.i4u.synthi_ai.sanus.commons.error.PlatformException.Kind;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ServiceAccountTest {

    private final AtomicInteger logins = new AtomicInteger();
    private HttpServer server;
    private String url;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        url = "http://127.0.0.1:" + server.getAddress().getPort();
        answer("/token", 200, "{\"access_token\":\"abc\",\"expires_in\":300}");
        answer("/missing", 404, "{}");
        answer("/refused", 409, "{\"detail\":\"already done\"}");
        answer("/broken", 500, "{}");
        server.createContext("/who", x -> {
            byte[] body = x.getRequestHeaders().getFirst("Authorization").getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(200, body.length);
            x.getResponseBody().write(body);
            x.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void callsWithItsOwnTokenAndTranslatesRefusals() {
        RestClient client = new ServiceAccount(new ServiceAccount.Settings(url + "/token", "me", "hidden", Duration.ofSeconds(3)), Clock.systemUTC()).client(url);
        assertThat(ask(client, "/who")).contains("Bearer abc");
        assertThat(ask(client, "/who")).contains("Bearer abc");
        assertThat(logins).hasValue(1);
        assertThat(ask(client, "/missing")).isEmpty();
        assertThatThrownBy(() -> ask(client, "/refused")).isInstanceOfSatisfying(PlatformException.class, e -> assertThat(e.kind()).isEqualTo(Kind.CONFLICT)).hasMessageContaining("already done");
        assertThatThrownBy(() -> ask(client, "/broken")).isInstanceOfSatisfying(PlatformException.class, e -> assertThat(e.kind()).isEqualTo(Kind.UNAVAILABLE));
        assertThat(new ServiceAccount.Settings("u", "me", "hidden", null).toString()).doesNotContain("hidden");
    }

    private static java.util.Optional<String> ask(RestClient client, String path) {
        return ServiceAccount.ask("the test service", () -> client.get().uri(path).retrieve().body(String.class));
    }

    private void answer(String path, int status, String body) {
        server.createContext(path, x -> {
            if (path.equals("/token")) {
                logins.incrementAndGet();
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().add("Content-Type", "application/json");
            x.sendResponseHeaders(status, bytes.length);
            x.getResponseBody().write(bytes);
            x.close();
        });
    }
}
