-- Primeira migration dos bancos das EMPRESAS (um conjunto separado do autenticador).
-- Aplicada pela API em cada banco parking_<slug> (provisionamento, T2.4; inicialização, T3.4),
-- conectada como o login da própria Empresa. O Flyway automático do Boot NÃO lê esta pasta.
--
-- tenant_metadata: o banco "diz de quem é". Na T3.3, ao abrir o pool de uma Empresa, a API lê o
-- slug daqui e confere com o cadastro; se não bater, a Empresa fica indisponível (503) em vez de
-- servir dados de outra (decisão P2 do plano 001).
--
-- Esta migration cria só a ESTRUTURA. A linha é gravada pelo provisionador, com o slug passado
-- como parâmetro (?), para que o valor nunca vire texto de SQL.

CREATE TABLE tenant_metadata (
    -- Truque da "tabela de uma linha só": a chave primária só aceita true e não se repete,
    -- então uma segunda linha é impossível.
    id             boolean     PRIMARY KEY DEFAULT true,
    -- Mesmo formato do slug no autenticador (tenant.slug), até 45 caracteres.
    tenant_slug    varchar(45) NOT NULL,
    provisioned_at timestamptz NOT NULL DEFAULT now(),

    CONSTRAINT ck_tenant_metadata_single_row CHECK (id),
    CONSTRAINT ck_tenant_metadata_slug CHECK (tenant_slug ~ '^[a-z0-9]+(-[a-z0-9]+)*$')
);
