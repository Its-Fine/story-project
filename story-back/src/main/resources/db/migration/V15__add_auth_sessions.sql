CREATE TABLE auth_sessions (
    id UUID PRIMARY KEY,
    family_id UUID NOT NULL,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    refresh_token_hash VARCHAR(64) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ NOT NULL,
    last_used_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    revocation_reason VARCHAR(40),
    replaced_by_session_id UUID REFERENCES auth_sessions(id) ON DELETE SET NULL,
    user_agent VARCHAR(512),
    ip_address VARCHAR(64),
    CONSTRAINT ck_auth_sessions_expiry CHECK (expires_at > created_at)
);

CREATE INDEX idx_auth_sessions_user_active
    ON auth_sessions (user_id, revoked_at, expires_at);
CREATE INDEX idx_auth_sessions_family
    ON auth_sessions (family_id);
CREATE INDEX idx_auth_sessions_expiry
    ON auth_sessions (expires_at);

GRANT SELECT ON TABLE auth_sessions TO story_auth, story_back, story_admin;
GRANT INSERT, UPDATE ON TABLE auth_sessions TO story_auth;
GRANT UPDATE ON TABLE auth_sessions TO story_back, story_admin;
