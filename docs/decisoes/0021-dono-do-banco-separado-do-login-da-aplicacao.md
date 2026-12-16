# 0021: Separar o dono do banco da Empresa do login que atende as requisições

- **Status:** aceito
- **Data:** 2026-12-15
- **Decidido por:** Gustavo
- **Análise de origem:** [005](../analises/005-robustez-multi-tenant-e-capacidade.md) (D14, D15 e a Q26 da revisão; achado M2 da [revisão 001](../revisoes/001-revisao-geral.md))
- **Complementa:** [0004](0004-menor-privilegio-nos-bancos.md) (o "usuário por Empresa, dono do banco" passa a ser dois papéis)

## Contexto e problema
Pelo ADR 0004, cada **Empresa** tem um login (`parking_<slug>_user`) que é dono do banco dela e, como o Flyway roda conectado com ele, dono de todas as tabelas. O pool do Hikari usa esse mesmo login. Dono pode tudo (`DROP`, `ALTER`, `TRUNCATE`) e os privilégios de dono não se tiram com `REVOKE`: uma injeção de SQL ou um bug numa requisição consegue apagar as tabelas da **Empresa**. Isso contradiz o espírito de menor privilégio do próprio ADR 0004.

## Fatores de decisão
- O login exposto às requisições não pode mudar a estrutura do banco (só DML).
- Poucos segredos por **Empresa**: cada senha a mais é mais uma coisa para cifrar, girar e vazar.
- Uma tabela criada por uma migration futura precisa funcionar sem lembrar de um `GRANT`.
- O provisionador (`parking_provisioner`) já recebe os papéis das **Empresas** com `SET TRUE, INHERIT FALSE` (T2.4b do plano 001).

## Opções consideradas
**Quem roda as migrations como dono (D14):**
1. Dono sem login (`NOLOGIN`); o Flyway conecta como o provisionador e assume o dono (`SET ROLE`)
2. Dono com login e senha própria, cifrada no cadastro

**Como a aplicação recebe os privilégios (D15):**
1. Privilégios padrão (`ALTER DEFAULT PRIVILEGES`) com `REVOKE` nas exceções
2. `GRANT` explícito em cada migration

## Decisão
Escolhidas: **dono sem login** e **privilégios padrão**.

Por **Empresa**, dois papéis:
- **`parking_<slug>_owner`** (`NOLOGIN`): dono do banco e de todos os objetos. Ninguém conecta como ele; só se assume o papel.
- **`parking_<slug>_app`** (`LOGIN`, `CONNECTION LIMIT` do [0022](0022-pools-em-cache-e-limite-por-instancia.md)): a senha cifrada do cadastro é a dele, e é ele que o pool usa. Tem `CONNECT` no banco e `SELECT, INSERT, UPDATE, DELETE` nas tabelas, e nada mais.

O provisionamento, nesta ordem:
1. Cria os dois papéis e concede os dois ao provisionador com `SET TRUE, INHERIT FALSE`.
2. Cria o banco com `OWNER parking_<slug>_owner`, revoga tudo de `PUBLIC` e concede `CONNECT` ao `_app` **e ao provisionador** (Q26).
3. Conectado ao banco da **Empresa**, como o dono (`SET ROLE`): `ALTER DEFAULT PRIVILEGES FOR ROLE <owner> IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO <app>`. Os privilégios padrão valem por banco e só para objetos futuros, por isso vêm antes da primeira migration.
4. As migrations, pelo Flyway conectado como o provisionador, que assume o dono já na abertura da conexão: o parâmetro `options=-c role=<owner>` do driver (`TenantFlyway`). Na implementação (T1.2), ele foi preferido ao *callback* `afterConnect`, a outra forma citada na análise: vale para **toda** conexão que o Flyway abrir, e as notas da versão do Flyway registram um bug justamente com o `SET ROLE` feito num *callback*. O `initSql` está obsoleto e sai no Flyway 13.
5. `REVOKE ALL ON flyway_schema_history FROM <app>` (o Flyway cria essa tabela como o dono, e ela herdaria o privilégio padrão) e `REVOKE INSERT, UPDATE, DELETE ON tenant_metadata FROM <app>`; a linha da `tenant_metadata` é gravada pelo dono.

As migrations da subida usam o mesmo caminho (provisionador + `SET ROLE`). Um teste lê os privilégios do `_app` no catálogo e falha se ele tiver qualquer coisa além do combinado.

### Consequências
- **Boas:** o pool não consegue `DROP`, `ALTER` nem `TRUNCATE`, nem mexer no histórico de migrations ou na `tenant_metadata`; continua um segredo só por **Empresa**, e o dono não tem senha nenhuma para vazar; toda tabela nova já nasce com os privilégios certos.
- **Ruins (e como lidamos com elas):**
  - O provisionador passa a ser usado na subida, e não "só no provisionamento", como o ADR 0004 dizia. Aceito: a API já tem essa credencial na memória. Evolução: tirar o provisionamento e as migrations da API.
  - O provisionador passa a **conectar** nos bancos das **Empresas** (Q26). A defesa da T2.4b muda de "não conecta" para "conecta, mas não enxerga dados sem `SET ROLE`" (as tabelas são do dono, e `PUBLIC` não tem privilégio). A T2.4b já dizia que essa defesa "não é uma parede": o provisionador sempre pôde se conceder acesso.
  - O privilégio padrão dá DML em **toda** tabela nova. Gatilho para trocar pela opção 2 (decisão do Gustavo): tabelas que a aplicação deveria só ler ou nunca apagar, num cenário com mais dados sensíveis.
  - Os bancos que já existem não são convertidos: o `dev` é zerado e recriado (D2 da análise). Em produção, a conversão seria um passo próprio (`REASSIGN OWNED`).

## Prós e contras das opções
### Dono sem login + provisionador com SET ROLE (escolhida)
- Bom, porque é um segredo só por **Empresa** e nenhuma senha de dono existe.
- Bom, porque reaproveita o `SET ROLE` que o provisionador já usa para restringir o `CONNECT`.
- Ruim, porque o provisionador fica mais tempo em uso e passa a conectar nos bancos das **Empresas**.

### Dono com login e senha própria
- Bom, porque o provisionador continua só no provisionamento.
- Ruim, porque são dois segredos por **Empresa** (coluna nova cifrada no autenticador) e uma credencial de dono decifrada a cada subida.

### Privilégios padrão com REVOKE nas exceções (escolhida)
- Bom, porque a tabela nova já nasce certa, sem depender da memória de quem escreve a migration.
- Ruim, porque é DML em tudo; as exceções exigem `REVOKE` explícito (a `flyway_schema_history` é a armadilha).

### GRANT explícito em cada migration
- Bom, porque permite privilégio fino por tabela (ex.: sem `DELETE` em `stay`).
- Ruim, porque um `GRANT` esquecido vira `permission denied` (`500`) e a migration precisa de um *placeholder* com o nome do papel.

## Referências
- [PostgreSQL 17: ALTER DEFAULT PRIVILEGES](https://www.postgresql.org/docs/17/sql-alterdefaultprivileges.html)
- [PostgreSQL 17: Privileges](https://www.postgresql.org/docs/17/ddl-priv.html)
- [PostgreSQL 17: CREATE ROLE](https://www.postgresql.org/docs/17/sql-createrole.html)
- [PostgreSQL 15: notas da versão (o schema `public`)](https://www.postgresql.org/docs/15/release-15.html)
- [Flyway: Init SQL (obsoleto, use o `afterConnect`)](https://documentation.red-gate.com/fd/init-sql-224919686.html)
- [Redgate Simple Talk: A Template for Managing Database Privileges](https://red-gate.com/simple-talk/databases/postgresql/postgresql-basics-a-template-for-managing-database-privileges/)
