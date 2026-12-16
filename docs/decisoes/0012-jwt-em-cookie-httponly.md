# 0012: Enviar o JWT num cookie HttpOnly, com proteção contra CSRF

- **Status:** aceito
- **Data:** 2026-12-14
- **Decidido por:** Gustavo
- **Análise de origem:** [003](../analises/003-autenticacao.md)

## Contexto e problema
O JWT ([0011](0011-jwt-com-sessao-no-banco.md)) precisa viajar entre o front (uma SPA, no próximo ciclo) e a API. O padrão dos tutoriais é o header `Authorization: Bearer`, com o token guardado pelo JavaScript. Onde o navegador guarda o token decide o que um script malicioso na página (XSS) consegue fazer.

## Fatores de decisão
- Um XSS não pode levar o token embora para usá-lo de outra máquina.
- O **Usuário** continua logado ao recarregar a página (F5).
- Aprender CSRF, assunto frequente em entrevistas.

## Opções consideradas
1. Header `Authorization: Bearer`, com o token guardado pelo JavaScript
2. Cookie `HttpOnly`, com proteção contra CSRF

## Decisão
Escolhida: **opção 2**.

- O login devolve o JWT num cookie `HttpOnly`, `Secure` e `SameSite=Strict`.
- Um `BearerTokenResolver` nosso lê o token do cookie (o Spring lê do header por padrão e não traz leitor de cookie).
- CSRF com o `csrf.spa()` do Spring Security: um cookie `XSRF-TOKEN`, que o front lê e devolve no header `X-XSRF-TOKEN` em toda requisição que altera dados.

### Consequências
- **Boas:** o JavaScript nunca vê o token; o RFC 10017 põe os padrões sem token no JavaScript como os mais seguros; o **Usuário** continua logado no F5.
- **Ruins (e como lidamos com elas):**
  - Um XSS ainda age enquanto a página está aberta (só não leva o token). Mitigação: escapar o que se exibe; a revogação imediata limita o estrago.
  - CSRF passa a existir. Mitigação: `SameSite=Strict` e o token CSRF.
  - Testar com `curl` fica mais trabalhoso (login, guardar o cookie e mandar o token CSRF). O plano entrega um script de exemplo.
  - O front precisa de CORS com credenciais, se estiver em outra porta no `dev`. (Resolvido pela [0017](0017-front-e-api-na-mesma-origem.md): front e API na mesma origem, sem CORS.)

## Prós e contras das opções
### Header Authorization: Bearer
- Bom, porque é o padrão do Spring, simples de testar e sem CSRF.
- Ruim, porque o JavaScript guarda o token: em memória, ele se perde no F5; no `localStorage` ou no `sessionStorage`, um XSS o lê e o leva embora.

### Cookie HttpOnly
- Bom, porque o token nunca chega ao JavaScript e sobrevive ao F5.
- Ruim, porque exige a proteção contra CSRF e um leitor de cookie no Resource Server.

## Referências
- [RFC 10017: OAuth 2.0 for Browser-Based Applications](https://datatracker.ietf.org/doc/rfc10017/)
- [Spring Security 7: CSRF](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html)
- [Spring Security 7: Bearer Tokens](https://docs.spring.io/spring-security/servlet/oauth2/resource-server/bearer-tokens.html)
