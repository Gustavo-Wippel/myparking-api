# 0005: Padronizar os erros com ProblemDetail e não revelar Empresas inexistentes

- **Status:** aceito
- **Data:** 2026-12-03
- **Decidido por:** Gustavo
- **Análise de origem:** [001](../analises/001-multi-tenant.md)
- **Complementado por:** [0015](0015-nao-revelar-se-um-email-existe.md) (erros de autenticação; a chave `X-Platform-Key` e o `PLATFORM_KEY_INVALID` deixam de existir)

## Contexto e problema
A API não tinha um formato de erro padrão (havia um TODO no `ParkingController`). O multi-tenant cria situações novas de erro: requisição sem **Empresa**, **Empresa** inexistente, **Empresa suspensa** e **Empresa** temporariamente indisponível. A forma de responder faz parte do contrato da API com os clientes e tem implicações de segurança.

## Fatores de decisão
- Um único formato de erro em toda a API, de preferência um padrão.
- Não permitir que alguém descubra quais **Empresas** existem tentando slugs.
- Uma **Empresa suspensa** deve receber uma mensagem clara (RN-02).
- Os erros devem ser rastreáveis nos logs.

## Opções consideradas
1. `ProblemDetail` (RFC 9457) com códigos próprios; **Empresa** inexistente responde `403` genérico
2. `ProblemDetail`, com **Empresa** inexistente respondendo `404`
3. Um formato de erro próprio

## Decisão
Escolhida: **opção 1**.

| Situação | Status | Código |
|---|---|---|
| Sem **Empresa** | `400` | `TENANT_REQUIRED` |
| **Empresa** inexistente | `403` | mensagem genérica, sem confirmar existência |
| **Empresa suspensa** | `403` | `TENANT_SUSPENDED` |
| **Empresa** indisponível (migração falhou, banco fora do ar, falha na verificação de integridade) ou ainda não `ACTIVE` (`PROVISIONING`, `FAILED`) | `503` | `TENANT_UNAVAILABLE` |
| Transição de status inválida ou alteração simultânea | `409` | `TENANT_STATUS_CONFLICT` |
| Slug ou CNPJ já cadastrado (só nos endpoints da plataforma) | `409` | `TENANT_ALREADY_EXISTS` |
| Chave da plataforma ausente ou inválida | `401` | `PLATFORM_KEY_INVALID` |

Os códigos `TENANT_ALREADY_EXISTS` e `PLATFORM_KEY_INVALID` e o `503` para **Empresas** fora de `ACTIVE` foram definidos no [plano 001](../planos/001-multi-tenant.md). Revelar que uma **Empresa** já existe é aceitável nos endpoints da plataforma, porque quem os chama já é o **Admin da plataforma**.

Todo erro traz o `requestId` (o mesmo do header `X-Request-ID`).

### Consequências
- **Boas:** um formato padrão, que o Spring suporta nativamente; nenhuma enumeração de **Empresas** por `404`; o suporte encontra o log pelo `requestId`.
- **Ruins (e como lidamos com elas):**
  - Usar `403` para "não existe" foge do óbvio (`404`). É intencional, para não confirmar a existência de uma **Empresa**.
  - O `TENANT_SUSPENDED` revela que a **Empresa** existe. É aceito: a regra de negócio exige a mensagem clara, e a partir do ciclo de autenticação a **Empresa** virá do token do próprio **Usuário**.

## Prós e contras das opções
### ProblemDetail + 403 genérico
- Bom, porque é um padrão RFC, nativo do Spring e não enumerável.
- Ruim, porque o `403` para um recurso inexistente surpreende quem não conhece o motivo.

### ProblemDetail + 404
- Bom, porque é semanticamente óbvio.
- Ruim, porque permite descobrir quais slugs existem.

### Formato próprio
- Bom, porque dá total liberdade.
- Ruim, porque reinventa um padrão e os clientes precisam aprender um formato novo.

## Referências
- [RFC 9457: Problem Details for HTTP APIs](https://www.rfc-editor.org/rfc/rfc9457)
- [Spring Framework: Error Responses (ProblemDetail)](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-rest-exceptions.html)
