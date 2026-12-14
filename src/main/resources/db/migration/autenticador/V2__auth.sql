-- Usuários, Vínculos e Sessões (análise 003, ADRs 0011, 0013 e 0014).
-- O autenticador só autentica (ADR 0013): o nome e o Perfil de cada Usuário ficam no banco da Empresa.

-- "user" é palavra reservada no Postgres (exigiria aspas em todo SQL): a tabela é app_user.
CREATE TABLE app_user (
    -- UUID v7 gerado pela aplicação. É o MESMO id do cadastro do Usuário no banco de cada Empresa.
    id             uuid         PRIMARY KEY,
    -- Gravado sempre em minúsculas e sem espaços nas pontas (RN-01): a CHECK garante isso, e o UNIQUE
    -- simples passa a valer "sem diferenciar maiúsculas". 254 é o máximo prático de um e-mail (RFC 5321).
    email          varchar(254) NOT NULL,
    -- {argon2}$argon2id$... (ADR 0016). Nulo enquanto o Convite não é aceito: sem hash, não há login.
    password_hash  varchar(255),
    -- O Admin da plataforma (ADR 0014). Não tem Vínculo; entra em qualquer Empresa.
    platform_admin boolean      NOT NULL DEFAULT false,
    version        bigint       NOT NULL,
    created_at     timestamptz  NOT NULL,
    updated_at     timestamptz  NOT NULL,

    CONSTRAINT uk_app_user_email UNIQUE (email),
    CONSTRAINT ck_app_user_email CHECK (email = lower(btrim(email)) AND email LIKE '_%@_%'),
    CONSTRAINT ck_app_user_password_hash CHECK (password_hash IS NULL OR password_hash LIKE '{%}%')
);

-- Responde "existe algum Admin?" na subida (RN-18) sem varrer a tabela.
CREATE INDEX ix_app_user_platform_admin ON app_user (id) WHERE platform_admin;

-- O Vínculo, só a existência: "o Usuário X pode entrar na Empresa Y" (D19). Permite ao login listar as
-- Empresas de um Usuário sem abrir o banco de cada uma. O Perfil fica no banco da Empresa.
CREATE TABLE membership (
    user_id    uuid        NOT NULL,
    tenant_id  uuid        NOT NULL,
    created_at timestamptz NOT NULL,

    CONSTRAINT pk_membership PRIMARY KEY (user_id, tenant_id),
    CONSTRAINT fk_membership_user FOREIGN KEY (user_id) REFERENCES app_user (id),
    CONSTRAINT fk_membership_tenant FOREIGN KEY (tenant_id) REFERENCES tenant (id)
);

-- A PK atende "as Empresas do Usuário X"; este índice, "os Usuários da Empresa Y".
CREATE INDEX ix_membership_tenant ON membership (tenant_id);

-- A Sessão (ADR 0011): o JWT carrega o id dela (claim sid), e cada requisição confere se ela vale.
-- Encerrar a Sessão (logout, troca de senha, revogação) derruba o token na requisição seguinte.
CREATE TABLE user_session (
    id            uuid        PRIMARY KEY,
    user_id       uuid        NOT NULL,
    -- Nulo na Sessão "Plataforma" do Admin (sem Empresa).
    tenant_id     uuid,
    created_at    timestamptz NOT NULL,
    -- 4 horas depois do login (D12). O exp do JWT é igual a este instante.
    expires_at    timestamptz NOT NULL,
    revoked_at    timestamptz,
    -- Por que foi encerrada: LOGOUT, NEW_LOGIN, PASSWORD_CHANGED, PASSWORD_RESET, ROLE_CHANGED, MEMBERSHIP_REVOKED.
    revoke_reason varchar(30),

    CONSTRAINT fk_user_session_user FOREIGN KEY (user_id) REFERENCES app_user (id),
    CONSTRAINT fk_user_session_tenant FOREIGN KEY (tenant_id) REFERENCES tenant (id),
    CONSTRAINT ck_user_session_expires CHECK (expires_at > created_at),
    -- Encerrada sempre com motivo, e motivo só em Sessão encerrada.
    CONSTRAINT ck_user_session_revoked CHECK ((revoked_at IS NULL) = (revoke_reason IS NULL))
);

-- "Encerrar as Sessões ativas do Usuário X (numa Empresa)": índice parcial, só com as ativas.
CREATE INDEX ix_user_session_active ON user_session (user_id, tenant_id) WHERE revoked_at IS NULL;

-- Quem mudou o status da Empresa (RF-13). Nulo nas linhas anteriores ao login (e na criação pelo
-- perfil dev, que não tem Usuário).
ALTER TABLE tenant_status_history ADD COLUMN changed_by uuid;
ALTER TABLE tenant_status_history
    ADD CONSTRAINT fk_tenant_status_history_changed_by FOREIGN KEY (changed_by) REFERENCES app_user (id);
