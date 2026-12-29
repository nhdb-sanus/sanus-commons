package com.i4u.synthi_ai.sanus.commons.signing;

import com.i4u.synthi_ai.sanus.commons.model.Json;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Signs with ES256 (P-256). A failure throws {@link IllegalStateException}, without any secret in its message. */
public interface Signer {

    /** Every version still published, the current one last. */
    List<SigningKey> keys(String name);

    /** @return raw signature, R then S, 64 bytes */
    byte[] sign(SigningKey key, byte[] content);

    /**
     * Stable reference to a person, which cannot be reversed or tested by someone without the key.
     *
     * @param scope for example the country: the same person has another reference in another scope
     */
    String pseudonym(String scope, String value);

    default SigningKey current(String name) {
        return keys(name).getLast();
    }

    default String jwt(String name, String type, Map<String, ?> claims) {
        return jwt(current(name), type, Map.of(), claims);
    }

    /** @param header added to {@code alg}, {@code typ} and {@code kid} */
    default String jwt(SigningKey key, String type, Map<String, ?> header, Map<String, ?> claims) {
        Map<String, Object> all = new LinkedHashMap<>(header);
        all.put("alg", "ES256");
        all.put("typ", type);
        all.put("kid", key.jwk().getKeyID());
        var encoder = Base64.getUrlEncoder().withoutPadding();
        String content = encoder.encodeToString(Json.STRICT.writeValueAsBytes(all)) + "." + encoder.encodeToString(Json.STRICT.writeValueAsBytes(claims));
        return content + "." + encoder.encodeToString(sign(key, content.getBytes(StandardCharsets.US_ASCII)));
    }
}
