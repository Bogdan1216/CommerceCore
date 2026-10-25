package com.commercecore.identity.api;

import java.util.Map;

import com.commercecore.identity.infrastructure.security.SigningKeys;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class JwksController {
    private final SigningKeys keys;

    public JwksController(SigningKeys keys) {
        this.keys = keys;
    }

    @GetMapping("/.well-known/jwks.json")
    public Map<String, Object> publicKeys() {
        return keys.publicJwks();
    }
}
