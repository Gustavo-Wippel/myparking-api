# 0017: Servir o front e a API na mesma origem, com um proxy reverso

- **Status:** aceito
- **Data:** 2026-12-14
- **Decidido por:** Gustavo
- **Análise de origem:** [004](../analises/004-front.md)

## Contexto e problema
O front (uma SPA) e a API são dois servidores: no `dev`, o Vite na porta 5173 e o Spring Boot na 8080. A Sessão viaja num cookie `HttpOnly`, e o CSRF usa um cookie `XSRF-TOKEN` que o JavaScript lê e devolve num header ([0012](0012-jwt-em-cookie-httponly.md)). A questão é se o navegador vê o front e a API como **uma origem** ou como **duas**. Isso decide se a API precisa de CORS e se o front consegue ler o `XSRF-TOKEN`.

## Fatores de decisão
- O CSRF da 0012 precisa funcionar em produção, e não só no `dev`.
- Não abrir a API para outra origem com credenciais sem necessidade.
- Não mudar a API para servir o front.
- O front fica num repositório separado ([0018](0018-front-em-repositorio-separado.md)).

## Opções consideradas
1. Uma origem só, com um proxy reverso na frente: o Vite no `dev` e um Nginx (ou *load balancer*) na produção
2. Duas origens, com CORS (`app.myparking.com` e `api.myparking.com`)
3. O front empacotado no jar do Spring Boot

## Decisão
Escolhida: **opção 1**.
- O navegador fala só com um endereço.
- O proxy repassa os caminhos da API (`/auth`, `/platform`, `/units`, `/stays`, `/users`, `/vehicle-catalog`) para o Spring Boot.
- O resto do tráfego é o front.

No `dev`, o proxy é o `server.proxy` do Vite. Na produção, ele fica para o ciclo de deploy.

### Consequências
- **Boas:**
  - Sem CORS: a API não muda.
  - O front lê o `XSRF-TOKEN` em qualquer ambiente.
  - O `dev` se comporta como a produção.
  - A consequência ruim "CORS com credenciais no `dev`" da 0012 deixa de existir.
- **Ruins (e como lidamos com elas):**
  - A produção precisa de um proxy reverso. É peça padrão de qualquer deploy, e fica registrada para o ciclo de deploy.
  - A lista de caminhos da API fica no proxy. Uma rota nova com outro prefixo precisa entrar nela; o Playwright pega o esquecimento, porque a chamada cairia no front.

## Prós e contras das opções
### Uma origem, com proxy reverso
- Bom, porque é o cenário que o RFC 10017 descreve para front e API num domínio comum: o cookie da Sessão e o CSRF funcionam sem nada a mais.
- Bom, porque não mexe na API.
- Ruim, porque exige o proxy na produção.

### Duas origens, com CORS
- Bom, porque ensina o CORS na prática e dispensa o proxy.
- Ruim, porque, em produção, o JavaScript do `app.` não lê o cookie `XSRF-TOKEN` gravado pelo `api.`. Todo POST levaria 403, e a API precisaria mudar o cookie (um `Domain` comum).
- Ruim, porque no `dev` isso passaria despercebido: os cookies ignoram a porta, e `localhost:5173` lê o cookie de `localhost:8080`. O erro só apareceria em produção.
- Ruim, porque abre a API para outra origem com credenciais, mais uma configuração que precisa estar certa.

### O front no jar do Spring Boot
- Bom, porque é uma origem só também na produção, num único processo.
- Ruim, porque o build do Maven passaria a precisar do Node e do build de outro repositório (0018).
- Ruim, porque a API precisaria devolver o `index.html` nas rotas do front.

## Referências
- [RFC 10017: OAuth 2.0 for Browser-Based Applications](https://datatracker.ietf.org/doc/rfc10017/)
- [Vite: `server.proxy`](https://vite.dev/config/server-options#server-proxy)
- [MDN: Set-Cookie (escopo do cookie por host)](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Set-Cookie)
- [Spring Security 7: CSRF (Single-Page Applications)](https://docs.spring.io/spring-security/reference/7.0/servlet/exploits/csrf.html)
- [dbi services: evitar CORS no dev com o proxy do Vite](https://www.dbi-services.com/blog/avoid-cors-requests-in-development-mode-with-vite/)
