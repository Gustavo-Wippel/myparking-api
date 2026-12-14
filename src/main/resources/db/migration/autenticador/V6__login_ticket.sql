-- O tíquete de login (RN-06; plano 003, T4.1): o comprovante entre os dois passos do login.
--
-- O primeiro passo confere e-mail e senha. Quem pode escolher (o Admin, ou um Usuário com Vínculo em
-- mais de uma Empresa) recebe a lista e um tíquete. O segundo passo troca o tíquete e a escolha pela
-- Sessão, sem pedir a senha de novo. É o mesmo desenho do "stateToken" de provedores como a Okta.
--
-- Como os tokens dos links (V4), só o HASH (SHA-256) é guardado: o tíquete tem 256 bits aleatórios.
-- Vale 2 minutos e uma vez só. As linhas vencidas são apagadas a cada tíquete emitido.
CREATE TABLE login_ticket (
    id          uuid        PRIMARY KEY,
    ticket_hash bytea       NOT NULL,
    user_id     uuid        NOT NULL,
    created_at  timestamptz NOT NULL,
    expires_at  timestamptz NOT NULL,
    -- Uso único: preenchido quando a Sessão é aberta.
    used_at     timestamptz,

    CONSTRAINT uq_login_ticket_hash UNIQUE (ticket_hash),
    CONSTRAINT fk_login_ticket_user FOREIGN KEY (user_id) REFERENCES app_user (id),
    CONSTRAINT ck_login_ticket_hash CHECK (octet_length(ticket_hash) = 32),
    CONSTRAINT ck_login_ticket_expiry CHECK (expires_at > created_at)
);

-- Atende a limpeza dos vencidos.
CREATE INDEX ix_login_ticket_expiry ON login_ticket (expires_at);
