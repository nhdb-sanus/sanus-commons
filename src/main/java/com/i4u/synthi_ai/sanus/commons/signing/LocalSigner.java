package com.i4u.synthi_ai.sanus.commons.signing;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.text.ParseException;
import java.util.Base64;
import java.util.List;

/** One key given in the settings, for every name. For development. */
public class LocalSigner implements Signer {

    private final ECKey key;

    public LocalSigner(String jwk) {
        ECKey read;
        try {
            read = ECKey.parse(jwk == null ? "" : jwk);
        } catch (ParseException | IllegalArgumentException e) {
            // The cause could quote the key.
            throw new IllegalArgumentException("A P-256 private key is expected, as a JWK");
        }
        if (!Curve.P_256.equals(read.getCurve()) || !read.isPrivate()) {
            throw new IllegalArgumentException("A P-256 private key is expected, as a JWK");
        }
        this.key = read;
    }

    @Override
    public List<SigningKey> keys(String name) {
        try {
            return List.of(new SigningKey(name, new ECKey.Builder(key.getCurve(), key.getX(), key.getY()).keyIDFromThumbprint().build(), 1));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public byte[] sign(SigningKey ignored, byte[] content) {
        try {
            Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
            signature.initSign(key.toECPrivateKey());
            signature.update(content);
            return signature.sign();
        } catch (GeneralSecurityException | JOSEException e) {
            throw new IllegalStateException("Local signature failed", e);
        }
    }

    @Override
    public String pseudonym(String scope, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getD().decode(), "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal((scope + '\n' + value).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Local pseudonym failed", e);
        }
    }
}
