-- Cadastro de Empresas (tenants) da plataforma e histórico de status.
-- Referências: RF-01, RF-09, RN-11, RN-12; ADRs 0003, 0004 e 0006.
--
-- As CHECKs repetem regras que a API também valida: são a última linha de defesa contra um dado
-- inválido gravado por fora da API (um script manual, um bug).

CREATE TABLE tenant (
    -- UUID v7 gerado pela aplicação (Hibernate): ordenado pelo tempo, amigável ao índice.
    id                    uuid         PRIMARY KEY,
    -- Identificador legível e IMUTÁVEL (RN-12). Até 45 caracteres para que parking_<slug>_user
    -- caiba em ^parking_[a-z0-9_]{1,50}$ (ADR 0003).
    slug                  varchar(45)  NOT NULL,
    name                  varchar(150) NOT NULL,
    -- Sem máscara e em maiúsculas; aceita o formato numérico e o alfanumérico (RN-11).
    -- varchar e não char(14): o char(n) do Postgres completa com espaços e confunde comparações.
    cnpj                  varchar(14)  NOT NULL,
    status                varchar(20)  NOT NULL,
    -- Onde fica o banco da Empresa (ADR 0001: banco por Empresa).
    db_host               varchar(255) NOT NULL,
    db_port               integer      NOT NULL,
    db_name               varchar(63)  NOT NULL,
    db_username           varchar(63)  NOT NULL,
    -- Senha do usuário do banco, criptografada com AES-GCM (nonce + texto cifrado) (ADR 0004).
    -- Anulável: é gerada no provisionamento.
    db_password_encrypted bytea,
    -- Travamento otimista (@Version): cada UPDATE confere e incrementa (RN-10, ADR 0006).
    version               bigint       NOT NULL,
    created_at            timestamptz  NOT NULL,
    updated_at            timestamptz  NOT NULL,

    CONSTRAINT uk_tenant_slug UNIQUE (slug),
    CONSTRAINT uk_tenant_cnpj UNIQUE (cnpj),
    CONSTRAINT ck_tenant_slug CHECK (slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    CONSTRAINT ck_tenant_cnpj CHECK (cnpj ~ '^[0-9A-Z]{12}[0-9]{2}$'),
    CONSTRAINT ck_tenant_status CHECK (status IN ('PROVISIONING', 'ACTIVE', 'SUSPENDED', 'FAILED')),
    CONSTRAINT ck_tenant_db_port CHECK (db_port BETWEEN 1 AND 65535),
    CONSTRAINT ck_tenant_db_name CHECK (db_name ~ '^parking_[a-z0-9_]{1,50}$'),
    CONSTRAINT ck_tenant_db_username CHECK (db_username ~ '^parking_[a-z0-9_]{1,50}$')
);

-- Uma linha por mudança de status (RF-09). Só recebe INSERTs: nunca é alterada nem apagada.
CREATE TABLE tenant_status_history (
    id              uuid         PRIMARY KEY,
    tenant_id       uuid         NOT NULL,
    -- Nulo só na primeira linha (criação da Empresa: "nada" -> PROVISIONING).
    previous_status varchar(20),
    new_status      varchar(20)  NOT NULL,
    -- Obrigatório na suspensão (RN-13); a regra fica na entidade Tenant.
    reason          varchar(500),
    changed_at      timestamptz  NOT NULL,

    CONSTRAINT fk_tenant_status_history_tenant FOREIGN KEY (tenant_id) REFERENCES tenant (id),
    CONSTRAINT ck_tenant_status_history_previous
        CHECK (previous_status IN ('PROVISIONING', 'ACTIVE', 'SUSPENDED', 'FAILED')),
    CONSTRAINT ck_tenant_status_history_new
        CHECK (new_status IN ('PROVISIONING', 'ACTIVE', 'SUSPENDED', 'FAILED'))
);

-- O Postgres NÃO cria índice para chave estrangeira automaticamente (só para PK e UNIQUE).
-- Este índice atende "o histórico da Empresa X, em ordem".
CREATE INDEX ix_tenant_status_history_tenant ON tenant_status_history (tenant_id, changed_at);
