package com.i4u.synthi_ai.sanus.commons.signing;

import com.nimbusds.jose.jwk.ECKey;

/**
 * @param name    name in the settings of the service, such as {@code status}
 * @param jwk     public part only; its {@code kid} is the thumbprint
 * @param version version in the vault
 */
public record SigningKey(String name, ECKey jwk, int version) {
}
