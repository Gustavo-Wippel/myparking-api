# 0018: Manter o front num repositório separado, com a documentação no da API

- **Status:** aceito
- **Data:** 2026-12-14
- **Decidido por:** Gustavo
- **Análise de origem:** [004](../analises/004-front.md)

## Contexto e problema
O ciclo 004 cria o front do MyParking. O fluxo do PDI (análise, ADRs, plano e implementação) vive no repositório da API. É preciso decidir se o código do front entra neste repositório, numa pasta, ou num repositório próprio.

## Fatores de decisão
- O front e a API têm ferramentas diferentes: npm e Maven.
- O fluxo do PDI e o histórico das decisões precisam continuar num lugar só.
- O projeto é de uma pessoa: manter dois repositórios tem custo.

## Opções consideradas
1. Uma pasta `frontend/` no repositório da API
2. Um repositório separado (`myparking-web`)

## Decisão
Escolhida: **opção 2**, o repositório `myparking-web`.
- **Neste repositório:** a análise, as ADRs e o plano do front, e as mudanças na API que o front pedir.
- **No `myparking-web`:** só o código das telas e os testes do Playwright.
- **O vínculo:** o README do front aponta para cá e explica como subir a API, os bancos e o Mailpit, dos quais o front depende.

### Consequências
- **Boas:**
  - Cada lado tem o seu ciclo de vida, as suas ferramentas e o seu histórico.
  - É a separação mais comum no mercado entre um front e uma API.
- **Ruins (e como lidamos com elas):**
  - Uma feature que mexe nos dois lados vira dois PRs. Mitigação: o plano diz em qual repositório cada tarefa acontece.
  - Os tipos do front podem sair de sincronia com os DTOs da API. Mitigação: o TypeScript aponta os campos que mudaram, e o Playwright pega o que passar.
  - Empacotar o front no jar da API fica mais difícil. Esse é um dos motivos da [0017](0017-front-e-api-na-mesma-origem.md).

## Prós e contras das opções
### Pasta `frontend/` no repositório da API
- Bom, porque um PR por ciclo leva a API e as telas juntas, e a apresentação clona um repositório só.
- Ruim, porque mistura npm e Maven no mesmo repositório e no mesmo pipeline.

### Repositório separado
- Bom, porque cada lado evolui e é versionado sozinho.
- Ruim, porque são dois repositórios para manter em sincronia, e a documentação fica longe do código do front.

## Referências
- [Análise 004, D2](../analises/004-front.md)
