package com.i4u.synthi_ai.sanus.commons.client;

import com.i4u.synthi_ai.sanus.commons.error.PlatformException;
import com.i4u.synthi_ai.sanus.commons.error.PlatformException.Kind;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;

/** Calls to other services with the account of this one (OAuth 2.0 client credentials). */
public class ServiceAccount {

    @ConfigurationProperties("sanus.commons.service-account")
    public record Settings(String tokenUri, String clientId, String clientSecret, @DefaultValue("3s") Duration timeout) {

        /** The secret must never reach a log. */
        @Override
        public String toString() {
            return "Settings[tokenUri=" + tokenUri + ", clientId=" + clientId + "]";
        }
    }

    private final Settings settings;
    private final Clock clock;
    private final JdkClientHttpRequestFactory factory;
    private String token;
    private Instant renewAt = Instant.EPOCH;

    public ServiceAccount(Settings settings, Clock clock) {
        this.settings = settings;
        this.clock = clock;
        this.factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(settings.timeout()).build());
        this.factory.setReadTimeout(settings.timeout());
    }

    /** Each call carries the token of the service. */
    public RestClient client(String baseUrl) {
        return RestClient.builder().baseUrl(baseUrl).requestFactory(factory).requestInterceptor((request, body, next) -> {
            request.getHeaders().setBearerAuth(token());
            return next.execute(request, body);
        }).build();
    }

    /**
     * Empty when the other service answers 404. Its refusals (409, 422) become ours; anything else means it is unavailable.
     *
     * @param service readable name, shown to the caller
     */
    public static <T> Optional<T> ask(String service, Supplier<T> call) {
        try {
            return Optional.ofNullable(call.get());
        } catch (RestClientResponseException e) {
            switch (e.getStatusCode().value()) {
                case 404 -> {
                    return Optional.empty();
                }
                case 409 -> throw new PlatformException(Kind.CONFLICT, "Refused by " + service + ": " + detail(e), e);
                case 422 -> throw new PlatformException(Kind.UNPROCESSABLE, "Refused by " + service + ": " + detail(e), e);
                default -> throw new PlatformException(Kind.UNAVAILABLE, service + " does not answer, try again later", e);
            }
        } catch (RestClientException e) {
            throw new PlatformException(Kind.UNAVAILABLE, service + " does not answer, try again later", e);
        }
    }

    private static String detail(RestClientResponseException e) {
        try {
            JsonNode problem = e.getResponseBodyAs(JsonNode.class);
            return problem == null ? "" : problem.path("detail").asString("");
        } catch (RuntimeException unreadable) {
            return "";
        }
    }

    private synchronized String token() {
        if (clock.instant().isBefore(renewAt)) {
            return token;
        }
        var form = new LinkedMultiValueMap<String, String>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", settings.clientId());
        form.add("client_secret", settings.clientSecret());
        JsonNode answer;
        try {
            answer = RestClient.builder().requestFactory(factory).build().post().uri(settings.tokenUri()).contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
                    .retrieve().body(JsonNode.class);
        } catch (RestClientException e) {
            throw new PlatformException(Kind.UNAVAILABLE, "The identity provider does not answer, try again later", e);
        }
        String granted = answer == null ? "" : answer.path("access_token").asString("");
        if (granted.isEmpty()) {
            throw new PlatformException(Kind.UNAVAILABLE, "The identity provider gave no token");
        }
        token = granted;
        renewAt = clock.instant().plusSeconds(answer.path("expires_in").asLong(0) * 2 / 3);
        return token;
    }
}
