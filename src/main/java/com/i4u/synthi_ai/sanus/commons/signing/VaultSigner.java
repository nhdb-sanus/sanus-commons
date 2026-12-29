package com.i4u.synthi_ai.sanus.commons.signing;

import com.i4u.synthi_ai.sanus.commons.signing.SigningProperties.Auth;
import com.i4u.synthi_ai.sanus.commons.signing.SigningProperties.Vault;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** Transit engine of OpenBao or Vault: the private key never leaves it. Rotating the key there is enough, old versions stay published. */
public class VaultSigner implements Signer {

    private static final Duration KEYS_KEPT = Duration.ofMinutes(1);

    private final Vault config;
    private final Map<String, String> names;
    private final String pseudonymKey;
    private final Clock clock;
    private final RestClient client;
    private Session session;
    private final Map<String, Known> known = new ConcurrentHashMap<>();

    private record Session(String token, Instant renewAt) {
    }

    private record Known(List<SigningKey> keys, Instant readAt) {
    }

    public VaultSigner(SigningProperties properties, Clock clock) {
        this.config = properties.vault();
        this.names = properties.keys();
        this.pseudonymKey = properties.pseudonymKey();
        this.clock = clock;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(config.timeout()).build());
        factory.setReadTimeout(config.timeout());
        this.client = RestClient.builder().baseUrl(config.url()).requestFactory(factory).build();
    }

    /** When the vault is down, the last known keys are still valid. */
    @Override
    public List<SigningKey> keys(String name) {
        Known last = known.get(name);
        if (last != null && clock.instant().isBefore(last.readAt().plus(KEYS_KEPT))) {
            return last.keys();
        }
        try {
            List<SigningKey> read = read(name);
            known.put(name, new Known(read, clock.instant()));
            return read;
        } catch (IllegalStateException e) {
            if (last == null) {
                throw e;
            }
            return last.keys();
        }
    }

    @Override
    public byte[] sign(SigningKey key, byte[] content) {
        String[] parts = call(token -> client.post().uri("/v1/{mount}/sign/{key}/sha2-256", config.mount(), inVault(key.name())).header("X-Vault-Token", token)
                .body(Map.of("input", Base64.getEncoder().encodeToString(content), "key_version", key.version(), "marshaling_algorithm", "jws"))
                .retrieve().body(JsonNode.class)).at("/data/signature").asString("").split(":");
        if (parts.length != 3) {
            throw new IllegalStateException("Unexpected signature from the vault");
        }
        return Base64.getUrlDecoder().decode(parts[2]);
    }

    /** Always version 1 of the key: rotating it would change every reference already recorded. */
    @Override
    public String pseudonym(String scope, String value) {
        if (pseudonymKey == null) {
            throw new IllegalStateException("sanus.commons.signing.pseudonym-key is not set");
        }
        String input = Base64.getEncoder().encodeToString((scope + '\n' + value).getBytes(StandardCharsets.UTF_8));
        String[] parts = call(token -> client.post().uri("/v1/{mount}/hmac/{key}/sha2-256", config.mount(), pseudonymKey).header("X-Vault-Token", token)
                .body(Map.of("input", input, "key_version", 1)).retrieve().body(JsonNode.class)).at("/data/hmac").asString("").split(":");
        if (parts.length != 3) {
            throw new IllegalStateException("Unexpected answer from the vault");
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(Base64.getDecoder().decode(parts[2]));
    }

    private String inVault(String name) {
        String key = names.get(name);
        if (key == null) {
            throw new IllegalStateException("No key named " + name + " in sanus.commons.signing.keys");
        }
        return key;
    }

    private List<SigningKey> read(String name) {
        String key = inVault(name);
        List<SigningKey> keys = call(token -> client.get().uri("/v1/{mount}/keys/{key}", config.mount(), key).header("X-Vault-Token", token)
                .retrieve().body(JsonNode.class)).at("/data/keys").propertyStream()
                .map(e -> new SigningKey(name, jwk(e.getValue().path("public_key").asString("")), Integer.parseInt(e.getKey())))
                .sorted(Comparator.comparingInt(SigningKey::version)).toList();
        if (keys.isEmpty()) {
            throw new IllegalStateException("No key " + key + " in the vault");
        }
        return keys;
    }

    private static ECKey jwk(String pem) {
        try {
            byte[] der = Base64.getMimeDecoder().decode(pem.replaceAll("-----[A-Z ]+-----", ""));
            var key = (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der));
            return new ECKey.Builder(Curve.P_256, key).keyIDFromThumbprint().build();
        } catch (GeneralSecurityException | JOSEException | IllegalArgumentException e) {
            throw new IllegalStateException("The vault key must be of type ecdsa-p256", e);
        }
    }

    /** A refused token is renewed once: its session may have been revoked early. */
    private JsonNode call(Function<String, JsonNode> request) {
        JsonNode response;
        try {
            try {
                response = request.apply(token(false));
            } catch (RestClientResponseException e) {
                if (config.auth() != Auth.KUBERNETES || e.getStatusCode().value() != 403) {
                    throw e;
                }
                response = request.apply(token(true));
            }
        } catch (RestClientResponseException e) {
            throw new IllegalStateException("The vault answered " + e.getStatusCode().value());
        } catch (RestClientException e) {
            throw new IllegalStateException("The vault cannot be reached");
        }
        if (response == null) {
            throw new IllegalStateException("Empty answer from the vault");
        }
        return response;
    }

    private synchronized String token(boolean renew) {
        if (config.auth() == Auth.TOKEN) {
            return config.token();
        }
        if (renew || session == null || !clock.instant().isBefore(session.renewAt())) {
            try {
                // Read each time: Kubernetes renews this file.
                String jwt = Files.readString(Path.of(config.tokenFile())).strip();
                JsonNode granted = client.post().uri("/v1/auth/{mount}/login", config.kubernetesMount()).body(Map.of("role", config.role(), "jwt", jwt)).retrieve().body(JsonNode.class);
                String token = granted == null ? "" : granted.at("/auth/client_token").asString("");
                if (token.isEmpty()) {
                    throw new IllegalStateException("The vault refused the login");
                }
                session = new Session(token, clock.instant().plusSeconds(granted.at("/auth/lease_duration").asLong(0) * 2 / 3));
            } catch (IOException e) {
                throw new IllegalStateException("Service account token cannot be read");
            }
        }
        return session.token();
    }
}
