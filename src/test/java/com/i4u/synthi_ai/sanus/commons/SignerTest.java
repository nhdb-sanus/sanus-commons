package com.i4u.synthi_ai.sanus.commons;

import com.i4u.synthi_ai.sanus.commons.signing.LocalSigner;
import com.i4u.synthi_ai.sanus.commons.signing.Signer;
import com.i4u.synthi_ai.sanus.commons.signing.SigningKey;
import com.i4u.synthi_ai.sanus.commons.signing.SigningProperties;
import com.i4u.synthi_ai.sanus.commons.signing.SigningProperties.Auth;
import com.i4u.synthi_ai.sanus.commons.signing.SigningProperties.Mode;
import com.i4u.synthi_ai.sanus.commons.signing.SigningProperties.Vault;
import com.i4u.synthi_ai.sanus.commons.signing.VaultSigner;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The same behaviour with a real OpenBao and with a local key. */
@Testcontainers
class SignerTest {

    @Container
    static final GenericContainer<?> BAO = new GenericContainer<>("openbao/openbao:2.7.4").withEnv("BAO_DEV_ROOT_TOKEN_ID", "root").withEnv("BAO_ADDR", "http://127.0.0.1:8200")
            .withEnv("BAO_TOKEN", "root").withExposedPorts(8200).waitingFor(Wait.forHttp("/v1/sys/health"));

    @Test
    void signsWithTheVault() throws Exception {
        bao("secrets enable transit");
        bao("write -f transit/keys/first type=ecdsa-p256");
        bao("write -f transit/keys/people type=hmac key_size=32");
        Signer signer = vault("root");
        behaves(signer);
        String person = signer.pseudonym("KE", "P-1");
        SigningKey before = signer.current("status");

        bao("write -f transit/keys/first/rotate");
        bao("write -f transit/keys/people/rotate");
        Signer restarted = vault("root");
        assertThat(restarted.keys("status")).hasSize(2).first().isEqualTo(before);
        assertThat(restarted.pseudonym("KE", "P-1")).isEqualTo(person);
        assertThatThrownBy(() -> restarted.keys("unknown")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> vault("wrong").keys("status")).isInstanceOf(IllegalStateException.class).hasMessageNotContaining("wrong");
    }

    @Test
    void signsWithALocalKey() throws Exception {
        String key = new ECKeyGenerator(Curve.P_256).generate().toJSONString();
        behaves(new LocalSigner(key));
        assertThat(new LocalSigner(key).keys("status").getFirst().jwk().isPrivate()).isFalse();
        assertThatThrownBy(() -> new LocalSigner("{\"d\":\"secret\"}")).isInstanceOf(IllegalArgumentException.class).hasMessageNotContaining("secret").hasNoCause();
    }

    private static void behaves(Signer signer) throws Exception {
        SignedJWT jwt = SignedJWT.parse(signer.jwt("status", "test+jwt", Map.of("sub", "a")));
        assertThat(jwt.verify(new ECDSAVerifier(signer.current("status").jwk()))).isTrue();
        assertThat(jwt.getHeader().getType().getType()).isEqualTo("test+jwt");
        assertThat(jwt.getHeader().getKeyID()).isEqualTo(signer.current("status").jwk().getKeyID());
        assertThat(signer.pseudonym("KE", "P-1")).isEqualTo(signer.pseudonym("KE", "P-1")).matches("[A-Za-z0-9_-]{43}")
                .isNotEqualTo(signer.pseudonym("RW", "P-1")).isNotEqualTo(signer.pseudonym("KE", "P-2"));
    }

    private static Signer vault(String token) {
        return new VaultSigner(new SigningProperties(Mode.VAULT, Map.of("status", "first"), "people", null,
                new Vault("http://" + BAO.getHost() + ":" + BAO.getMappedPort(8200), "transit", Auth.TOKEN, token, null, "kubernetes", null, Duration.ofSeconds(5))), Clock.systemUTC());
    }

    private static void bao(String command) throws Exception {
        var result = BAO.execInContainer(("bao " + command).split(" "));
        assertThat(result.getExitCode()).as(command + ": " + result.getStderr()).isZero();
    }
}
