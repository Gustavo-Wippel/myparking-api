-- As Unidades de cada Operador (análise 003, RN-15; plano 003, T5.4): o Operador só alcança as Unidades
-- atribuídas a ele. Gestor e Consultor não têm linhas aqui: eles alcançam todas.
--
-- Uma tabela de ligação (muitos para muitos): um Operador em várias Unidades, uma Unidade com vários
-- Operadores. As duas chaves estrangeiras ficam no mesmo banco, o da Empresa: o banco garante que não
-- existe atribuição para uma Unidade ou um cadastro que não existem.
CREATE TABLE operator_unit (
    user_id    uuid        NOT NULL REFERENCES tenant_user (id),
    unit_id    bigint      NOT NULL REFERENCES unit (id),
    created_at timestamptz NOT NULL,

    PRIMARY KEY (user_id, unit_id)
);

-- A chave primária já atende "as Unidades do Operador" (user_id vem primeiro). Este índice atende o
-- caminho contrário, "os Operadores da Unidade", e as checagens da chave estrangeira em unit.
CREATE INDEX ix_operator_unit_unit ON operator_unit (unit_id);
