# 0011: Autenticar com um JWT assinado (HS256) e uma Sessão no banco, sem refresh token

- **Status:** aceito
- **Data:** 2026-12-14
- **Decidido por:** Gustavo
- **Análise de origem:** [003](../analises/003-autenticacao.md)

## Contexto e problema
A **Empresa** de uma requisição vinha do header `X-Tenant-ID`, forjável e por isso restrito aos perfis `dev` e `test`. Era preciso autenticar o **Usuário** e fazer a **Empresa** vir de algo que só a API emite. A regra de negócio que decidiu o desenho: **um acesso cortado vale na hora** (D4 da análise 003): "não pode ter brecha; pense num **Gestor** demitido". Um JWT puro é *stateless*: o servidor confere a assinatura e não consulta nada, então não há como cancelá-lo antes do vencimento.

## Fatores de decisão
- Revogação imediata (revogar **Vínculo**, mudar **Perfil**, trocar ou redefinir a senha).
- O JWT está entre os objetivos do PDI (`CLAUDE.md`).
- O objetivo do ciclo é arquitetura e regras de negócio, não treinar autenticação: o mínimo de código de autenticação próprio.
- O projeto já consulta o autenticador a cada requisição (o status da **Empresa**, sem cache): o custo de uma consulta por requisição já é aceito.

## Opções consideradas
1. **Sessão** no servidor, sem JWT (Spring Session JDBC, cookie com um id aleatório)
2. **JWT + Sessão no banco, sem refresh token**
3. JWT curto + refresh token com rotação + **Sessão** no banco
4. Um servidor de autorização (Spring Authorization Server ou Keycloak)

## Decisão
Escolhida: **opção 2**, porque mantém o JWT do PDI, revoga na hora e tem pouco código nosso.

- O login (`POST /auth/login`) confere a senha, grava uma linha em `user_session` no autenticador e emite um JWT com o `JwtEncoder` do Spring Security: `sub` (o **Usuário**), `sid` (a **Sessão**), a **Empresa**, o **Perfil**, `iss`, `aud` e `exp` igual ao vencimento da **Sessão** (4 horas, RN-07).
- A validação é a do *OAuth2 Resource Server* do Spring: assinatura, algoritmo, `exp`, `iss`, `aud`, mais um validador nosso que confere se a **Sessão** do `sid` está ativa (não encerrada nem vencida).
- Revogar é marcar a **Sessão** como encerrada: a próxima requisição recebe `401`.
- **Algoritmo HS256**, com chave aleatória de 256 bits vinda de variável de ambiente. Só HS256 é aceito, configurado explicitamente (o Spring aceita só RS256 por padrão).
- Sem refresh token: a **Sessão** vence em 4 horas e o **Usuário** entra de novo.

### Consequências
- **Boas:** revogação imediata; a **Empresa** e o **Perfil** vêm assinados dentro do token; reaproveita o padrão "consulta por requisição" do status da **Empresa**; a criptografia é do Spring, não nossa.
- **Ruins (e como lidamos com elas):**
  - O JWT perde a vantagem *stateless*. A crítica de mercado é "um id de sessão vestido de JWT". Aceito: a consulta é pela chave primária (menos de 1 ms) e pode ser unida à do status da **Empresa**.
  - Quem tem a chave HS256 emite tokens de qualquer **Empresa**. Mitigação: chave só em variável de ambiente; um token forjado ainda precisa de um `sid` ativo; trocar a chave encerra todas as **Sessões**.
  - **Evolução:** **Sessões** no Redis, com expiração automática (TTL). Se o Redis for cache na frente do Postgres, revogar tem de apagar a chave nele também.

## Prós e contras das opções
### Sessão no servidor, sem JWT
- Bom, porque é o menor código (o Spring Session faz quase tudo, inclusive achar as **Sessões** de um **Usuário**) e o padrão mais seguro do RFC 10017 para apps de navegador.
- Ruim, porque tira o JWT do PDI.

### JWT + Sessão no banco, sem refresh
- Bom, porque mantém o JWT, revoga na hora e exige pouco código (login, a tabela e um validador).
- Ruim, porque consulta o banco do mesmo jeito que a opção 1.

### JWT curto + refresh com rotação + Sessão no banco
- Bom, porque é a arquitetura dos tutoriais e um assunto frequente em entrevistas.
- Ruim, porque é o maior código de autenticação (rotação, detecção de reuso, duas abas renovando ao mesmo tempo) e, com revogação imediata, o refresh quase não acrescenta segurança.

### Servidor de autorização
- Bom, porque é o padrão OAuth; o Keycloak traz tela de login, bloqueio e MFA.
- Ruim, porque é mais um servidor, ensina a configurar a ferramenta em vez do mecanismo, e o OAuth 2.1 não tem login direto com usuário e senha.

### HS256 contra ES384 (dentro da opção escolhida)
- HS256 é bom porque quem emite e quem valida é a mesma API (OWASP: HMAC com SHA-2 "Recommended"); é ruim se um dia outro serviço precisar validar sem poder emitir.
- ES384 é bom para esse caso (chave pública distribuível); é ruim aqui pela gestão de um par de chaves sem uso real.

## Referências
- [OWASP: JSON Web Token Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/JSON_Web_Token_Cheat_Sheet.html)
- [RFC 8725: JWT Best Current Practices](https://datatracker.ietf.org/doc/html/rfc8725)
- [RFC 10017: OAuth 2.0 for Browser-Based Applications](https://datatracker.ietf.org/doc/rfc10017/)
- [Spring Security 7: OAuth 2.0 Resource Server JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)
- [Spring Boot 4.0: Spring Session](https://docs.spring.io/spring-boot/4.0/reference/web/spring-session.html)
- [WorkOS: the stateless JWT logout problem](https://workos.com/blog/stateless-jwt-logout-problem)
