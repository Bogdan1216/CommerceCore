package com.commercecore.identity.infrastructure.persistence;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.commercecore.identity.application.AuthenticationFailedException;
import com.commercecore.identity.application.DuplicateEmailException;
import com.commercecore.identity.domain.IdentityUser;
import com.commercecore.identity.domain.Role;
import com.commercecore.identity.infrastructure.security.TokenSettings;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class IdentityStore {
    public record StoredUser(IdentityUser user, String passwordHash) {
        @Override
        public String toString() {
            return "StoredUser[passwordHash=REDACTED]";
        }
    }

    private record Family(UUID userId, Instant expiresAt, Instant revokedAt) { }
    private record RefreshRow(UUID id, String status, Instant expiresAt) { }
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final TokenSettings settings;

    public IdentityStore(JdbcTemplate jdbc, Clock clock, TokenSettings settings) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.settings = settings;
    }

    @Transactional
    public IdentityUser register(String normalizedEmail, String passwordHash) {
        UUID userId = UUID.randomUUID();
        Instant now = clock.instant();
        int inserted = jdbc.update("""
                INSERT INTO identity.users(id, normalized_email, password_hash, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT (normalized_email) DO NOTHING
                """, userId, normalizedEmail, passwordHash, Timestamp.from(now), Timestamp.from(now));
        if (inserted == 0) {
            throw new DuplicateEmailException();
        }
        jdbc.update("INSERT INTO identity.user_roles(user_id, role) VALUES (?, 'USER')", userId);
        return user(userId);
    }

    @Transactional(readOnly = true)
    public Optional<StoredUser> findByEmail(String normalizedEmail) {
        return jdbc.query("SELECT id, password_hash FROM identity.users WHERE normalized_email = ?",
                (row, index) -> new StoredUser(user(row.getObject("id", UUID.class)), row.getString("password_hash")),
                normalizedEmail).stream().findFirst();
    }

    @Transactional(readOnly = true)
    public IdentityUser get(UUID userId) {
        return user(userId);
    }

    @Transactional(readOnly = true)
    public Optional<String> notificationEmail(UUID userId) {
        return jdbc.queryForList("SELECT normalized_email FROM identity.users WHERE id = ?", String.class, userId)
                .stream().findFirst();
    }

    @Transactional
    public IdentityUser startFamily(UUID userId, String tokenHash) {
        UUID familyId = UUID.randomUUID();
        Instant now = clock.instant();
        Instant expiry = now.plus(settings.refreshLifetime());
        jdbc.update("""
                INSERT INTO identity.refresh_families(id, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)
                """, familyId, userId, Timestamp.from(now), Timestamp.from(expiry));
        insertToken(userId, familyId, tokenHash, now, expiry);
        return user(userId);
    }

    @Transactional
    public Optional<IdentityUser> rotate(String tokenHash, String replacementHash) {
        Optional<UUID> familyId = familyId(tokenHash);
        if (familyId.isEmpty()) {
            return Optional.empty();
        }
        Family family = lockFamily(familyId.get());
        if (family.revokedAt() != null) {
            return Optional.empty();
        }
        List<RefreshRow> rows = jdbc.query("""
                SELECT id, status, expires_at FROM identity.refresh_tokens WHERE token_hash = ? FOR UPDATE
                """, (row, index) -> new RefreshRow(row.getObject("id", UUID.class), row.getString("status"),
                row.getTimestamp("expires_at").toInstant()), tokenHash);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        RefreshRow token = rows.getFirst();
        Instant now = clock.instant();
        if (token.status().equals("ROTATED")) {
            revokeFamily(familyId.get(), now);
            return Optional.empty();
        }
        if (!token.status().equals("ACTIVE")) {
            return Optional.empty();
        }
        if (!token.expiresAt().isAfter(now) || !family.expiresAt().isAfter(now)) {
            revokeFamily(familyId.get(), now);
            return Optional.empty();
        }
        jdbc.update("UPDATE identity.refresh_tokens SET status = 'ROTATED', rotated_at = ? WHERE id = ?",
                Timestamp.from(now), token.id());
        insertToken(family.userId(), familyId.get(), replacementHash, now, family.expiresAt());
        return Optional.of(user(family.userId()));
    }

    @Transactional
    public void logout(String tokenHash) {
        Optional<UUID> familyId = familyId(tokenHash);
        if (familyId.isPresent()) {
            lockFamily(familyId.get());
            revokeFamily(familyId.get(), clock.instant());
        }
    }

    private Optional<UUID> familyId(String tokenHash) {
        return jdbc.queryForList("SELECT family_id FROM identity.refresh_tokens WHERE token_hash = ?",
                UUID.class, tokenHash).stream().findFirst();
    }

    private Family lockFamily(UUID familyId) {
        return jdbc.queryForObject("SELECT user_id, expires_at, revoked_at FROM identity.refresh_families WHERE id = ? FOR UPDATE",
                (row, index) -> new Family(row.getObject("user_id", UUID.class), row.getTimestamp("expires_at").toInstant(),
                        row.getTimestamp("revoked_at") == null ? null : row.getTimestamp("revoked_at").toInstant()), familyId);
    }

    private void revokeFamily(UUID familyId, Instant now) {
        jdbc.update("UPDATE identity.refresh_families SET revoked_at = COALESCE(revoked_at, ?) WHERE id = ?",
                Timestamp.from(now), familyId);
        jdbc.update("""
                UPDATE identity.refresh_tokens SET status = 'REVOKED', revoked_at = ?
                WHERE family_id = ? AND status = 'ACTIVE'
                """, Timestamp.from(now), familyId);
    }

    private void insertToken(UUID userId, UUID familyId, String hash, Instant now, Instant expiry) {
        jdbc.update("""
                INSERT INTO identity.refresh_tokens(id, user_id, family_id, token_hash, status, expires_at, created_at)
                VALUES (?, ?, ?, ?, 'ACTIVE', ?, ?)
                """, UUID.randomUUID(), userId, familyId, hash, Timestamp.from(expiry), Timestamp.from(now));
    }

    private IdentityUser user(UUID userId) {
        List<IdentityUser> users = jdbc.query("SELECT normalized_email, created_at FROM identity.users WHERE id = ?",
                (row, index) -> {
                    Set<Role> roles = jdbc.queryForList("SELECT role FROM identity.user_roles WHERE user_id = ?",
                            String.class, userId).stream().map(Role::valueOf).collect(Collectors.toUnmodifiableSet());
                    if (roles.isEmpty()) {
                        throw new IllegalStateException("Identity must have a role");
                    }
                    return new IdentityUser(userId, row.getString("normalized_email"), roles,
                            row.getTimestamp("created_at").toInstant());
                }, userId);
        return users.stream().findFirst().orElseThrow(AuthenticationFailedException::new);
    }
}
