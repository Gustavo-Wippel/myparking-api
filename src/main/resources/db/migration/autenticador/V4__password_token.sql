-- Tokens dos links de Convite e de redefinição de senha (RN-12; plano 003, T3.2 e T3.3).
--
-- Só o HASH (SHA-256) do token é guardado, como uma senha: quem lê o banco (um backup vazado, um
-- relatório) não consegue usar o link. SHA-256, e não Argon2: o token tem 256 bits aleatórios, não há
-- dicionário para testar; o hash lento só serve para segredos escolhidos por pessoas.
CREATE TABLE password_token (
    id         uuid        PRIMARY KEY,
    token_hash bytea       NOT NULL,
    user_id    uuid        NOT NULL,
    -- INVITE: definir a primeira senha (24 horas). RESET: esqueci minha senha (30 minutos).
    purpose    varchar(10) NOT NULL,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    -- Uso único: preenchido quando o link é usado.
    used_at    timestamptz,

    CONSTRAINT uq_password_token_hash UNIQUE (token_hash),
    CONSTRAINT fk_password_token_user FOREIGN KEY (user_id) REFERENCES app_user (id),
    CONSTRAINT ck_password_token_hash CHECK (octet_length(token_hash) = 32),
    CONSTRAINT ck_password_token_purpose CHECK (purpose IN ('INVITE', 'RESET')),
    CONSTRAINT ck_password_token_expiry CHECK (expires_at > created_at)
);

-- Atende "os links ainda válidos deste Usuário para esta finalidade" (o reenvio invalida o anterior).
CREATE INDEX ix_password_token_user ON password_token (user_id, purpose) WHERE used_at IS NULL;
