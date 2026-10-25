CREATE SCHEMA identity;

CREATE TABLE identity.users (
    id UUID CONSTRAINT pk_identity_users PRIMARY KEY,
    normalized_email VARCHAR(254) NOT NULL CONSTRAINT uq_identity_email UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_identity_email_not_blank CHECK (btrim(normalized_email) <> ''),
    CONSTRAINT ck_identity_password_encoded CHECK (password_hash LIKE '{%}%')
);

CREATE TABLE identity.user_roles (
    user_id UUID NOT NULL REFERENCES identity.users(id),
    role VARCHAR(16) NOT NULL,
    CONSTRAINT pk_identity_user_roles PRIMARY KEY (user_id, role),
    CONSTRAINT ck_identity_role CHECK (role IN ('USER', 'ADMIN'))
);

CREATE TABLE identity.refresh_families (
    id UUID CONSTRAINT pk_refresh_families PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES identity.users(id),
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT uq_refresh_family_owner UNIQUE (id, user_id),
    CONSTRAINT ck_refresh_family_expiry CHECK (expires_at > created_at)
);

CREATE TABLE identity.refresh_tokens (
    id UUID CONSTRAINT pk_refresh_tokens PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES identity.users(id),
    family_id UUID NOT NULL,
    token_hash VARCHAR(64) NOT NULL CONSTRAINT uq_refresh_hash UNIQUE,
    status VARCHAR(16) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    rotated_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT fk_refresh_family_owner FOREIGN KEY (family_id, user_id)
        REFERENCES identity.refresh_families(id, user_id),
    CONSTRAINT ck_refresh_hash CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_refresh_status CHECK (status IN ('ACTIVE', 'ROTATED', 'REVOKED')),
    CONSTRAINT ck_refresh_expiry CHECK (expires_at > created_at),
    CONSTRAINT ck_refresh_rotation_time CHECK ((status = 'ROTATED') = (rotated_at IS NOT NULL)),
    CONSTRAINT ck_refresh_revocation_time CHECK ((status = 'REVOKED') = (revoked_at IS NOT NULL))
);

CREATE INDEX ix_refresh_tokens_family ON identity.refresh_tokens(family_id);
CREATE UNIQUE INDEX uq_refresh_family_active ON identity.refresh_tokens(family_id) WHERE status = 'ACTIVE';
