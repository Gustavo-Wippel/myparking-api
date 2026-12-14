-- Bloqueio por tentativas de login (RN-04, ADR 0015): 5 falhas seguidas bloqueiam o e-mail por 15 minutos.
--
-- A chave é o hash SHA-256 do e-mail normalizado, e não o e-mail: a tabela recebe também tentativas
-- com e-mails que não existem (de terceiros, digitados errado), e não deve guardá-los em texto. O
-- contador é por conta, não por IP (OWASP Authentication Cheat Sheet): um ataque distribuído por muitos
-- IPs contra o mesmo e-mail continua contando.
CREATE TABLE login_failure (
    email_hash      bytea       PRIMARY KEY,
    -- Falhas seguidas dentro da janela de observação (15 minutos entre uma e outra).
    failures        integer     NOT NULL,
    last_failure_at timestamptz NOT NULL,
    -- Preenchido na quinta falha. Até este instante, o login responde como senha errada, mesmo certa.
    locked_until    timestamptz,

    CONSTRAINT ck_login_failure_hash CHECK (octet_length(email_hash) = 32),
    CONSTRAINT ck_login_failure_failures CHECK (failures >= 1)
);

-- Atende a limpeza das linhas vencidas, feita a cada falha registrada.
CREATE INDEX ix_login_failure_last_failure ON login_failure (last_failure_at);
