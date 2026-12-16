-- A busca da lista de Empresas (plano 004, T1.4; análise 004, D13): "contém o termo", sem diferenciar maiúsculas,
-- no nome, no slug e no CNPJ.
--
-- Por que um índice trigram: o B-tree só ajuda um LIKE quando o padrão começa fixo ('demo%'); com o % no começo
-- ('%demo%'), ele não sabe por onde começar e o banco lê a tabela inteira. A pg_trgm quebra cada texto em
-- trigramas ("demo" -> "  d", " de", "dem", "emo", "mo ") e o GIN guarda, para cada trigrama, as linhas que o têm:
-- o banco procura as linhas com todos os trigramas do termo e só depois confere o LIKE nelas.
--
-- A pg_trgm é uma extensão "trusted" desde o PostgreSQL 13: o dono do banco (parking_auth_app) pode criá-la sem
-- ser superusuário.
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- lower(name): a consulta compara lower(name) LIKE lower(termo), e o índice precisa ser da MESMA expressão.
CREATE INDEX ix_tenant_name_trgm ON tenant USING gin (lower(name) gin_trgm_ops);
-- O slug e o CNPJ já são gravados num formato só (minúsculas; maiúsculas e números), sem lower().
CREATE INDEX ix_tenant_slug_trgm ON tenant USING gin (slug gin_trgm_ops);
-- Com os três indexados, o planner junta os resultados (BitmapOr); um campo do OR sem índice obrigaria a ler a
-- tabela inteira, e os outros dois índices não serviriam de nada.
CREATE INDEX ix_tenant_cnpj_trgm ON tenant USING gin (cnpj gin_trgm_ops);
