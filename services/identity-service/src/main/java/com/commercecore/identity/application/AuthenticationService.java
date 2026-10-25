package com.commercecore.identity.application;

import java.util.UUID;

import com.commercecore.identity.domain.IdentityUser;
import com.commercecore.identity.infrastructure.persistence.IdentityStore;
import com.commercecore.identity.infrastructure.security.AccessTokens;
import com.commercecore.identity.infrastructure.security.RefreshCredentials;
import com.commercecore.identity.infrastructure.security.TokenSettings;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(propagation = Propagation.NEVER)
public class AuthenticationService {
    private final IdentityStore store;
    private final IdentityInputs inputs;
    private final PasswordEncoder passwords;
    private final RefreshCredentials refresh;
    private final AccessTokens access;
    private final TokenSettings settings;
    private final String dummyHash;

    public AuthenticationService(IdentityStore store, IdentityInputs inputs, PasswordEncoder passwords,
            RefreshCredentials refresh, AccessTokens access, TokenSettings settings) {
        this.store = store;
        this.inputs = inputs;
        this.passwords = passwords;
        this.refresh = refresh;
        this.access = access;
        this.settings = settings;
        dummyHash = passwords.encode(refresh.generate());
    }

    public IdentityUser register(String email, String password) {
        String normalized = inputs.email(email);
        inputs.registrationPassword(password);
        String encoded = passwords.encode(password);
        return store.register(normalized, encoded);
    }

    public AuthTokens login(String email, String password) {
        String normalized = inputs.email(email);
        inputs.loginPassword(password);
        IdentityStore.StoredUser stored = store.findByEmail(normalized).orElse(null);
        boolean matches = passwords.matches(password, stored == null ? dummyHash : stored.passwordHash());
        if (stored == null || !matches) {
            throw new AuthenticationFailedException();
        }
        String credential = refresh.generate();
        IdentityUser current = store.startFamily(stored.user().id(), refresh.digest(credential).orElseThrow());
        return tokens(current, credential);
    }

    public AuthTokens rotate(String credential) {
        String digest = refresh.digest(credential).orElseThrow(AuthenticationFailedException::new);
        String replacement = refresh.generate();
        IdentityUser user = store.rotate(digest, refresh.digest(replacement).orElseThrow())
                .orElseThrow(AuthenticationFailedException::new);
        // Expected rejection is raised only after the store transaction commits family revocation.
        return tokens(user, replacement);
    }

    public void logout(String credential) {
        refresh.digest(credential).ifPresent(store::logout);
    }

    public IdentityUser me(UUID userId) {
        return store.get(userId);
    }

    private AuthTokens tokens(IdentityUser user, String credential) {
        return new AuthTokens(access.issue(user), credential, "Bearer", settings.accessLifetime().toSeconds());
    }
}
