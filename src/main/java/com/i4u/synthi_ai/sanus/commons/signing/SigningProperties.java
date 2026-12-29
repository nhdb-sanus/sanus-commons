package com.i4u.synthi_ai.sanus.commons.signing;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.Map;

/**
 * @param mode         {@code VAULT}: keys never leave OpenBao or Vault. {@code LOCAL}: for development only
 * @param keys         name used by the code, then name of the key in the vault
 * @param pseudonymKey key of the vault used for {@link Signer#pseudonym}
 * @param privateKey   LOCAL only: private P-256 key as a JWK, used for every name
 */
@ConfigurationProperties("sanus.commons.signing")
public record SigningProperties(Mode mode, Map<String, String> keys, String pseudonymKey, String privateKey, Vault vault) {

    public enum Mode {LOCAL, VAULT}

    public enum Auth {TOKEN, KUBERNETES}

    public record Vault(@DefaultValue("http://localhost:8200") String url, @DefaultValue("transit") String mount, @DefaultValue("TOKEN") Auth auth, String token, String role,
                        @DefaultValue("kubernetes") String kubernetesMount, @DefaultValue("/var/run/secrets/kubernetes.io/serviceaccount/token") String tokenFile,
                        @DefaultValue("3s") Duration timeout) {
    }

    public SigningProperties {
        keys = keys == null ? Map.of() : keys;
        if (mode == Mode.VAULT && vault == null) {
            throw new IllegalArgumentException("sanus.commons.signing.vault is required when mode is VAULT");
        }
    }
}
