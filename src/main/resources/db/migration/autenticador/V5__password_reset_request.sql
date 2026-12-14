-- Os pedidos de "esqueci minha senha" (RN-12; plano 003, T3.3): no máximo 3 e-mails por hora para o
-- mesmo endereço; o excesso é descartado em silêncio (a resposta é sempre a mesma).
--
-- Como no bloqueio de login (V3), a chave é o SHA-256 do e-mail, e não o e-mail: os pedidos com e-mails
-- que não existem também são contados (contar só os que existem revelaria quais existem), e a tabela não
-- guarda e-mails de terceiros. As linhas com mais de uma hora são apagadas a cada pedido.
CREATE TABLE password_reset_request (
    id           bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email_hash   bytea       NOT NULL,
    requested_at timestamptz NOT NULL,

    CONSTRAINT ck_password_reset_request_hash CHECK (octet_length(email_hash) = 32)
);

-- Atende a contagem "pedidos deste e-mail na última hora" e a limpeza.
CREATE INDEX ix_password_reset_request ON password_reset_request (email_hash, requested_at);
CREATE INDEX ix_password_reset_request_time ON password_reset_request (requested_at);
