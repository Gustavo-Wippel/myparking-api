# 0003: Identificar a Empresa por UUID e slug imutável; nomear o banco como parking_<slug>

- **Status:** aceito
- **Data:** 2026-12-03
- **Decidido por:** Gustavo
- **Análise de origem:** [001](../analises/001-multi-tenant.md)

## Contexto e problema
Cada **Empresa** precisa de um identificador interno, de um identificador legível (que aparece em logs e no header `X-Tenant-ID` do perfil `dev`) e de um nome para o seu banco e o seu usuário no PostgreSQL. Os comandos `CREATE DATABASE` e `CREATE ROLE` **não aceitam parâmetros** (`?`): o nome entra concatenado no SQL.

## Fatores de decisão
- O identificador não pode ser adivinhável nem enumerável.
- Logs e bancos legíveis por humanos facilitam a operação.
- Nenhum texto digitado pode chegar sem validação a um comando SQL (SQL injection).
- Os nomes no PostgreSQL têm limite de 63 caracteres e regras de caracteres.

## Opções consideradas
1. UUID + slug; banco `parking_<slug>`
2. UUID + slug; banco gerado a partir do UUID
3. Id numérico sequencial
4. CNPJ como identificador
5. Banco com o nome da **Empresa** (`parking_<nome>`)

## Decisão
Escolhida: **UUID + slug, com o banco `parking_<slug>`**.
- O `id` é um UUID, a chave interna.
- O `slug` (ex.: `estacionamento-centro`) é único e **imutável**. O que pode mudar é só o nome de exibição da **Empresa**.
- O banco é `parking_<slug>` e o usuário, `parking_<slug>_user`, trocando `-` por `_`. Ambos são validados por `^parking_[a-z0-9_]{1,50}$` antes de qualquer comando SQL e gravados uma vez no provisionamento.
- O CNPJ é um atributo obrigatório, válido e único, mas não é identificador.

### Consequências
- **Boas:** bancos e logs legíveis; nenhum identificador enumerável; proteção contra SQL injection nos comandos de criação.
- **Ruins (e como lidamos com elas):**
  - Uma **Empresa** que queira trocar o slug não pode. É aceito: o slug é um identificador, como um CPF.
  - O slug fica limitado a caracteres simples e a um tamanho máximo, validados no cadastro.

## Prós e contras das opções
### UUID + slug; banco `parking_<slug>`
- Bom, porque é legível, seguro (com validação) e estável (imutável).
- Ruim, porque o slug não pode ser corrigido depois do cadastro.

### UUID + slug; banco a partir do UUID
- Bom, porque não há risco de injeção nem de colisão.
- Ruim, porque o nome `tenant_8f3a...` é ilegível na operação.

### Id numérico sequencial
- Bom, porque é simples.
- Ruim, porque é enumerável: quem vê o 7 tenta o 8.

### CNPJ como identificador
- Bom, porque é um dado real de negócio.
- Ruim, porque muda em fusões e reestruturações e é sensível para aparecer em logs e headers.

### Nome da Empresa no banco
- Bom, porque é o mais legível de todos.
- Ruim, porque tem acentos, espaços e símbolos, pode passar de 63 caracteres, muda com o tempo e abre caminho para SQL injection.

## Referências
- [PostgreSQL: Identifiers and Key Words](https://www.postgresql.org/docs/17/sql-syntax-lexical.html#SQL-SYNTAX-IDENTIFIERS)
