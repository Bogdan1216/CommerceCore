package com.commercecore.identity.infrastructure.security;

import java.security.interfaces.RSAPrivateCrtKey;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Map;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;

public final class SigningKeys {
    private final RSAKey key;
    private final RSAPublicKey publicKey;
    private final String keyId;

    public SigningKeys(RSAPublicKey publicKey, RSAPrivateKey privateKey, String keyId) {
        if (publicKey == null || privateKey == null || keyId == null || !keyId.matches("[A-Za-z0-9._:-]{1,128}")
                || publicKey.getModulus().bitLength() < 2048
                || !publicKey.getModulus().equals(privateKey.getModulus())
                || !(privateKey instanceof RSAPrivateCrtKey crt)
                || !publicKey.getPublicExponent().equals(crt.getPublicExponent())) {
            throw new IllegalArgumentException("A matching RSA keypair of at least 2048 bits and a stable key ID are required");
        }
        this.publicKey = publicKey;
        this.keyId = keyId;
        key = new RSAKey.Builder(publicKey).privateKey(privateKey).keyID(keyId)
                .keyUse(KeyUse.SIGNATURE).algorithm(JWSAlgorithm.RS256).build();
    }

    RSAKey signingKey() {
        return key;
    }

    public RSAPublicKey publicKey() {
        return publicKey;
    }

    public String keyId() {
        return keyId;
    }

    public Map<String, Object> publicJwks() {
        return new JWKSet(key.toPublicJWK()).toJSONObject();
    }

    @Override
    public String toString() {
        return "SigningKeys[privateMaterial=REDACTED]";
    }
}
