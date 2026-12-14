-- O cadastro dos Usuários na Empresa (análise 003, ADR 0013; plano 003, T3.2): nome, Perfil e se está
-- ativo. O autenticador guarda só o que serve para entrar (e-mail, senha, Vínculo); o que a pessoa é
-- DENTRO da Empresa fica aqui, no banco dela.
--
-- O id é o MESMO do Usuário no autenticador (UUID v7 gerado pela API): é a ligação entre os dois bancos,
-- sem chave estrangeira possível (são servidores diferentes). O cadastro nunca é apagado: as Estadias
-- vão apontar para ele (T5.2); revogar o Vínculo o marca como inativo (RN-19).
CREATE TABLE tenant_user (
    id             uuid         PRIMARY KEY,
    name           varchar(100) NOT NULL,
    -- Cópia do e-mail do autenticador, para a lista de Usuários da Empresa e para achar a sobra de um
    -- cadastro que falhou no meio (RN-11).
    email          varchar(254) NOT NULL,
    role           varchar(20)  NOT NULL,
    active         boolean      NOT NULL,
    -- O cadastro do Admin da plataforma quando ele entra na Empresa (RN-16, T4.1).
    platform_admin boolean      NOT NULL DEFAULT false,
    version        bigint       NOT NULL,
    created_at     timestamptz  NOT NULL,
    updated_at     timestamptz  NOT NULL,

    CONSTRAINT ck_tenant_user_name_trimmed CHECK (name = btrim(name) AND name <> ''),
    CONSTRAINT ck_tenant_user_email CHECK (email = lower(btrim(email)) AND email LIKE '_%@_%'),
    CONSTRAINT ck_tenant_user_role CHECK (role IN ('MANAGER', 'OPERATOR', 'CONSULTANT'))
);

-- Um cadastro por e-mail na Empresa. O e-mail já chega em minúsculas (a CHECK acima garante).
CREATE UNIQUE INDEX ux_tenant_user_email ON tenant_user (email);
