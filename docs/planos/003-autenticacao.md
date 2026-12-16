# Plano 003: Autenticação, Sessões e Perfis (JWT)

- **Análise:** [003](../analises/003-autenticacao.md)
- **ADRs:** [0011](../decisoes/0011-jwt-com-sessao-no-banco.md), [0012](../decisoes/0012-jwt-em-cookie-httponly.md), [0013](../decisoes/0013-autenticador-so-autentica.md), [0014](../decisoes/0014-admin-com-acesso-a-todas-as-empresas.md), [0015](../decisoes/0015-nao-revelar-se-um-email-existe.md), [0016](../decisoes/0016-senhas-argon2id-e-regras.md); continuam valendo [0002](../decisoes/0002-roteamento-sem-fallback.md) (sem banco padrão), [0004](../decisoes/0004-menor-privilegio-nos-bancos.md) (menor privilégio) e [0005](../decisoes/0005-respostas-de-erro-de-empresa.md) (`ProblemDetail`)
- **Status:** implementado e revisado pelo Gustavo em 2026-12-14 (as decisões novas estão no Registro de implementação)

> Convenção: cada tarefa inclui os próprios logs, o próprio tratamento de erros (`ProblemDetail`) e os próprios testes; nada disso fica para o fim. Nenhum log grava senha, JWT, token de **Convite** ou de redefinição, nem o e-mail de uma tentativa com e-mail inexistente (análise 003, seção 5).
>
> **Transição:** o header `X-Tenant-ID` continua funcionando até a Fase 4, quando o JWT o substitui. Assim cada fase entrega a API funcionando, e os testes existentes migram de uma vez só (T4.3).

## Decisões tomadas no planejamento
Confirmadas pelo Gustavo em 2026-12-14 (P4: `@PreAuthorize`; P5: BouncyCastle). Ele também autorizou implementar o plano inteiro sem perguntar a cada tarefa; decisões novas que surgirem ficam no registro de implementação, para revisão.

- **P1: pacotes.** Segue a regra do plano 002 ("o pacote diz em qual banco a entidade vive"):
  - `platform.auth`: **Usuário**, **Vínculo** (a existência), **Sessão**, tokens de **Convite** e de redefinição, tíquete de login e contagem do bloqueio. Ficam no autenticador, porque a unidade de persistência do autenticador já varre `platform` (`AuthDataSourceConfig`).
  - `tenant.user`: o cadastro do **Usuário** na **Empresa** (nome, **Perfil**, ativo) e a atribuição **Operador**↔**Unidade**.
  - `shared.security`: a configuração do Spring Security, o JWT, o leitor do cookie e o validador da **Sessão**.
- **P2: tabelas.**
  - Cada tarefa traz a migration das suas tabelas. Autenticador: `V2__auth.sql` (`app_user`, já que `user` é palavra reservada no Postgres; `membership`; `user_session`; `tenant_status_history.changed_by`), `V3__login_failure.sql`, `V4__password_token.sql` (**Convite** e redefinição, com a finalidade numa coluna), `V5__password_reset_request.sql` e `V6__login_ticket.sql`. As contagens guardam o hash do e-mail.
  - **Empresa:** `V6__tenant_user.sql` (`tenant_user`, com o id igual ao do **Usuário** no autenticador, gerado pela API como UUID v7), `V7__operator_unit.sql` e `V8__stay_by.sql` (`check_in_by` e `check_out_by` na `stay`).
- **P3: rotas.**
  - `POST /auth/login`, `POST /auth/login/tenant` (o segundo passo), `POST /auth/logout`, `GET /auth/me`
  - `PUT /auth/password`, `POST /auth/password-reset`, `POST /auth/password-reset/confirm` (serve também ao **Convite**)
  - `POST /platform/tenants/{id}/managers` (o **Admin** cadastra um **Gestor**)
  - `GET /users`, `POST /users`, `PUT /users/{id}/role`, `DELETE /users/{id}/membership`, `PUT /users/{id}/units`, `POST /users/{id}/invitation` (reenviar)
- **P4: como a matriz de permissões é aplicada.**
  - Por **Perfil** (quem pode o quê): `@PreAuthorize` nos controllers, com os papéis do JWT. A regra fica ao lado do endpoint.
  - Por **Unidade** (o **Operador**): no service, porque depende do banco; a **Unidade** alheia responde `404` (RN-15).
  - A alternativa, regras por URL na `SecurityFilterChain`, centraliza tudo num arquivo, mas afasta a regra do endpoint e repete os caminhos.
- **P5: Argon2 pelo BouncyCastle.** O `Argon2PasswordEncoder` é a implementação mais antiga e documentada do Spring Security. A alternativa com o Password4j é nova no Spring Security 7.
- **P6: no `dev`, os Gestores das Empresas de demonstração nascem por Convite.** O `DemoTenantsInitializer` cadastra um **Gestor** em cada uma, e o link chega ao Mailpit. Assim o fluxo real fica demonstrado e ninguém define a senha de outro, nem no `dev`.
- **P7: o `TenantFilter` entra na cadeia do Spring Security**, depois da autenticação (`addFilterAfter`), e deixa de ser um filtro solto com `@Order(HIGHEST_PRECEDENCE + 20)`. Hoje ele roda **antes** da cadeia do Spring Security, que fica na ordem `-100`. O `RequestIdFilter` continua o primeiro de todos.

## Fase 1: Fundamentos
Ao fim desta fase: o Spring Security está na API sem mudar o comportamento atual, as senhas têm hash e regras, e o primeiro **Admin** existe no autenticador.

- [x] **T1.1: Spring Security sem mudar o comportamento**
  - **O que:**
    - Dependências `spring-boot-starter-security` e `spring-boot-starter-oauth2-resource-server`.
    - Uma `SecurityFilterChain` que, por enquanto, libera tudo e desliga a sessão HTTP do Spring (`STATELESS`), para a API seguir igual: o `X-Tenant-ID` e a `X-Platform-Key` continuam valendo.
    - A chave HS256 lida de variável de ambiente (`JWT_SECRET`, Base64 de 32 bytes ou mais), validada na subida: a API não sobe sem ela ou com menos de 256 bits (RFC 8725).
  - **Arquivos:** `pom.xml`, `shared/security/SecurityConfig.java`, `shared/security/JwtProperties.java`, `application.yaml`, `.env` de exemplo, testes
  - **Conceito:** a cadeia de filtros do Spring Security (`DelegatingFilterProxy`, `SecurityFilterChain`, a ordem `-100` em relação aos nossos filtros); por que adicionar o starter tranca tudo por padrão.
  - **Aceite:** todos os testes existentes passam sem mudança; a API não sobe sem `JWT_SECRET` ou com uma chave curta. (base para a ADR 0011)
  - **Verificar:** `./mvnw verify`; subir sem `JWT_SECRET` e ver a mensagem de erro

- [x] **T1.2: Hash e regras de senha**
  - **O que:**
    - `PasswordEncoder` como `DelegatingPasswordEncoder` com o Argon2id por padrão (BouncyCastle, P5), nos parâmetros mínimos do OWASP ou acima.
    - `PasswordPolicy`: 15 a 64 caracteres, pelo menos uma maiúscula, um número e um caractere especial, espaços e acentos aceitos, fora da lista de senhas comuns (`common-passwords.txt`, carregada uma vez). Os erros vêm todos de uma vez, como no **Catálogo de veículos**.
  - **Arquivos:** `pom.xml`, `shared/security/PasswordConfig.java`, `platform/auth/PasswordPolicy.java`, `resources/common-passwords.txt`, testes
  - **Conceito:** hash lento e *memory-hard*; *salt*; o prefixo `{argon2}`, que permite trocar de algoritmo depois; o desvio consciente do NIST (ADR 0016); contar caracteres por *code point*, não por `char` (um acento ou emoji não pode contar dois).
  - **Aceite:** o hash começa com `{argon2}`; a mesma senha gera hashes diferentes; `matches` confere; as regras recusam cada caso com a mensagem certa, inclusive 14 e 65 caracteres e uma senha da lista. (RN-13, ADR 0016)
  - **Verificar:** `./mvnw test`

- [x] **T1.3: Usuários no autenticador e o primeiro Admin**
  - **O que:**
    - Migration `V2__auth.sql` com `app_user` (id UUID v7, e-mail com índice único sobre `lower(email)`, hash da senha que pode ser nulo até o **Convite** ser aceito, `platform_admin`, datas), `membership` (`user_id`, `tenant_id`, par único) e `user_session` (id, `user_id`, `tenant_id` que pode ser nulo, `created_at`, `expires_at`, `revoked_at`, motivo); `tenant_status_history.changed_by` com chave estrangeira para `app_user`, nula nas linhas antigas.
    - Entidades e repositórios em `platform.auth`.
    - `AdminBootstrap`: na subida, se não existir nenhum **Admin**, cria um com `ADMIN_EMAIL` e `ADMIN_PASSWORD`, que precisam passar pela `PasswordPolicy`. Log `INFO` sem a senha.
  - **Arquivos:** `db/migration/autenticador/V2__auth.sql`, `platform/auth/*`, `application.yaml`, testes
  - **Conceito:** `user` como palavra reservada; índice único de expressão para e-mail sem diferenciar maiúsculas (o mesmo recurso da **Unidade**); o problema do *bootstrap*.
  - **Aceite:** a V2 roda no autenticador; a primeira subida cria o **Admin** e as seguintes não criam outro; uma senha fraca em `ADMIN_PASSWORD` impede a subida; `A@x.com` e `a@x.com` não coexistem. (RF-14, RN-01, RN-18)
  - **Verificar:** `./mvnw verify`; `psql` no autenticador: `select email, platform_admin from app_user`

## Fase 2: Login do Admin e Sessão
Ao fim desta fase: o **Admin** entra com e-mail e senha e administra as **Empresas** pela **Sessão**; a `X-Platform-Key` deixa de existir.

- [x] **T2.1: Login e emissão do JWT**
  - **O que:**
    - `POST /auth/login` (por enquanto só para o **Admin**, numa **Sessão** "Plataforma"): confere e-mail e senha pelo `DaoAuthenticationProvider` do Spring, que calcula um hash falso quando o e-mail não existe; grava a `user_session` (vence em 4 horas); emite o JWT com o `NimbusJwtEncoder` (HS256; `sub`, `sid`, `role`, `iss`, `aud`, `exp` igual ao vencimento da **Sessão**); devolve o cookie `HttpOnly`, `Secure`, `SameSite=Strict`, com `Max-Age` de 4 horas.
    - Toda falha: `401 INVALID_CREDENTIALS`, "E-mail ou senha incorretos.".
    - `/auth/**` entra nas rotas sem **Empresa** do `TenantFilter`.
  - **Arquivos:** `platform/auth/LoginService.java`, `platform/auth/AuthController.java`, `shared/security/JwtIssuer.java`, `tenancy/TenantFilter.java`, testes
  - **Conceito:** a anatomia do JWT (cabeçalho, *claims*, assinatura) e por que assinado não é cifrado; os atributos do cookie.
  - **Aceite:** o login certo cria uma linha em `user_session` e devolve o cookie; o token decodificado (por exemplo, no jwt.io) mostra as *claims* e nenhum dado sensível; senha errada e e-mail inexistente dão a mesma resposta. (RF-01, RN-03, RN-07, ADR 0011)
  - **Verificar:** `curl -i -c cookies.txt -X POST localhost:8080/auth/login -H 'Content-Type: application/json' -d '{"email":"...","password":"..."}'`

- [x] **T2.2: Validação do token e da Sessão; logout e "quem sou eu"**
  - **O que:**
    - O *Resource Server* do Spring com o `NimbusJwtDecoder` de chave secreta: só HS256, `iss` e `aud` conferidos.
    - Um `BearerTokenResolver` que lê o cookie.
    - Um `OAuth2TokenValidator` que confere se a **Sessão** do `sid` está ativa (não encerrada nem vencida).
    - `POST /auth/logout` (encerra a **Sessão** e apaga o cookie) e `GET /auth/me`.
    - O id do **Usuário** vai para o MDC.
    - `401 UNAUTHENTICATED` para quem não tem **Sessão**, tem **Sessão** vencida ou encerrada.
  - **Arquivos:** `shared/security/*`, `platform/auth/SessionService.java`, `platform/auth/AuthController.java`, `shared/logging/*`, testes
  - **Conceito:** *stateless* contra *stateful*; a "lista da portaria"; `401` contra `403`; o ataque de troca de algoritmo (`none`, ou RS256 usando a chave HS256).
  - **Aceite:** `GET /auth/me` com o cookie devolve o **Admin**; depois do logout, o mesmo cookie dá `401`; uma **Sessão** encerrada direto no banco derruba o token **na próxima requisição**; um token com `alg: none`, com outra assinatura ou vencido dá `401`. (RF-02, RF-03, RN-07, RN-08, ADR 0011, ADR 0012)
  - **Verificar:** o teste de integração; `curl -b cookies.txt localhost:8080/auth/me`

- [x] **T2.3: CSRF e a plataforma pela Sessão**
  - **O que:**
    - `csrf.spa()` do Spring Security: o cookie `XSRF-TOKEN` e o header `X-XSRF-TOKEN` nas requisições que alteram dados.
    - `/platform/**` passa a exigir uma **Sessão** de **Admin** (`403 ACCESS_DENIED` para quem não é **Admin**).
    - Sai o `PlatformKeyFilter`, a propriedade `myparking.platform.key` e o `PLATFORM_KEY_INVALID`.
    - As mudanças de status de **Empresa** gravam o **Admin** em `changed_by`.
    - Script de exemplo `docs/scripts/login.sh` (login, guardar o cookie, ler o `XSRF-TOKEN` e enviá-lo).
  - **Arquivos:** `shared/security/SecurityConfig.java`, `shared/security/PlatformKeyFilter.java` (removido), `platform/*`, `application.yaml`, `AbstractIntegrationTest`, testes da plataforma, `docs/scripts/login.sh`
  - **Conceito:** CSRF e por que o cookie o torna possível; `SameSite`; o padrão *double-submit* do `XSRF-TOKEN`.
  - **Aceite:** `POST /platform/tenants` sem o header CSRF dá `403`; com ele, `201`; um `GET` não precisa do header; a suspensão grava quem a fez; nenhum teste usa a `X-Platform-Key`. (RF-13, RN-14 para a plataforma, ADR 0012, ADR 0015)
  - **Verificar:** `./mvnw verify`; o `docs/scripts/login.sh` suspendendo uma **Empresa**

- [x] **T2.4: Bloqueio por tentativas e tempo mínimo de resposta**
  - **O que:**
    - `login_failure` por hash do e-mail em minúsculas (SHA-256): 5 falhas seguidas bloqueiam por 15 minutos; um login certo zera; as linhas vencidas são apagadas (na própria consulta ou numa limpeza agendada).
    - Tempo mínimo de 200 ms no login, aplicado por um componente reutilizável (a T3.3 e a T5.1 o usam também).
    - `WARN` na falha (com o id do **Usuário** quando o e-mail existe) e no bloqueio.
  - **Arquivos:** `db/migration/autenticador/V3__login_failure.sql`, `platform/auth/LoginThrottle.java`, `shared/security/MinimumResponseTime.java`, testes
  - **Conceito:** força bruta; contador por conta e não por IP; negação de serviço dirigida; ataque de tempo e por que o tempo mínimo precisa de folga.
  - **Aceite:** a sexta tentativa dá a mesma resposta, mesmo com a senha certa; e-mail inexistente também é bloqueado; a tabela não tem nenhum e-mail em texto; as respostas de e-mail existente e inexistente levam ≥ 200 ms, e a diferença média entre elas fica abaixo de um limite definido no teste. (RN-03, RN-04, RN-05, ADR 0015)
  - **Verificar:** o teste de integração; `psql`: `select * from login_failure`

## Fase 3: Cadastro do Gestor e Convite
Ao fim desta fase: o **Admin** cadastra o **Gestor** de uma **Empresa**, o **Gestor** define a própria senha pelo **Convite** e consegue trocá-la ou redefini-la.

- [x] **T3.1: Envio de e-mail e o Mailpit**
  - **O que:**
    - Mailpit no `docker-compose.yml` (SMTP 1025, página 8025).
    - `spring-boot-starter-mail`; um `MailSender` nosso que monta o link com o endereço de `myparking.front-url`, nunca com o header `Host`.
    - Nos testes, o Mailpit num container, lido pela API HTTP dele.
  - **Arquivos:** `docker-compose.yml`, `pom.xml`, `application.yaml`, `application-dev.yaml`, `shared/mail/*`, `AbstractIntegrationTest`, testes
  - **Conceito:** SMTP; *Host header injection*; por que o `dev` usa um servidor que captura os e-mails.
  - **Aceite:** um e-mail de teste aparece no Mailpit; mandar `Host: evil.com` não muda o link. (RN-12)
  - **Verificar:** abrir `localhost:8025`

- [x] **T3.2: Cadastro do Gestor pelo Admin e o Convite**
  - **O que:**
    - Migration `V6__tenant_user.sql` nas **Empresas**: `tenant_user` (id igual ao do **Usuário**, nome, e-mail, **Perfil**, `active`, `platform_admin`, datas).
    - `password_token` no autenticador: hash do token, **Usuário**, finalidade (`INVITE` ou `RESET`), vencimento e uso.
    - `POST /platform/tenants/{id}/managers`, com a ordem da RN-19: confere o e-mail no autenticador; grava o `tenant_user` no banco da **Empresa** (com o usuário de banco dela); grava `app_user` e `membership`; envia o **Convite** (24 horas).
    - Os casos da RN-11: a sobra de um cadastro que falhou no meio é reaproveitada; e-mail usado dá `500` por um tratamento próprio, que **não** registra como bug.
    - Tempo mínimo de resposta.
  - **Arquivos:** `db/migration/tenant/V6__tenant_user.sql`, `db/migration/autenticador/V4__password_token.sql`, `tenant/user/*`, `platform/auth/*`, `platform/PlatformTenantController.java`, testes
  - **Conceito:** dois bancos sem transação e a ordem "segura na falha"; token de uso único guardado como hash; por que o `500` daqui precisa de tratamento próprio.
  - **Aceite:** o **Gestor** aparece nos dois bancos e o **Convite** chega ao Mailpit; com uma falha simulada entre a gravação na **Empresa** e a do autenticador, a nova tentativa dá `201` e não duplica nada; um e-mail com **Vínculo** ativo dá `500`, e o log não tem `ERROR` com *stack trace*. (RF-07, RN-11, RN-12, RN-19, ADR 0013, ADR 0015)
  - **Verificar:** o teste de integração; Mailpit; `psql` nos dois bancos

- [x] **T3.3: Definir a senha pelo link; esqueci a senha; trocar a senha**
  - **O que:**
    - `POST /auth/password-reset/confirm`: token e senha nova numa única chamada; vale para **Convite** e redefinição; marca o token como usado; a redefinição encerra todas as **Sessões** do **Usuário**.
    - `POST /auth/password-reset`: resposta sempre igual, tempo mínimo, no máximo 3 e-mails por hora por e-mail (`password_reset_request`, por hash), token de 30 minutos.
    - `PUT /auth/password`: pede a senha atual; encerra as outras **Sessões**, menos a atual.
    - Reenviar um **Convite** invalida o anterior (o endpoint em si entra na T5.1).
  - **Arquivos:** `db/migration/autenticador/V5__password_reset_request.sql`, `platform/auth/*`, testes
  - **Conceito:** as regras do *Forgot Password Cheat Sheet*; `Referrer-Policy: no-referrer` (requisito registrado para o front).
  - **Aceite:** o token serve uma vez; vencido ou usado dá a mesma recusa; o quarto pedido na mesma hora não envia e-mail e dá a mesma resposta; um e-mail inexistente dá a mesma resposta e não envia nada; a troca encerra as outras **Sessões**. (RF-04, RF-05, RF-06, RN-05, RN-08, RN-12, RN-13)
  - **Verificar:** o teste de integração; o fluxo pelo Mailpit com `curl`

## Fase 4: Login na Empresa e o fim do header
Ao fim desta fase: toda requisição de **Empresa** usa a **Empresa** do JWT; o `X-Tenant-ID` não existe mais em perfil nenhum.

- [x] **T4.1: Login numa Empresa**
  - **O que:**
    - O login lê o **Perfil** e o nome no `tenant_user` da **Empresa** e os coloca no JWT (`tenant`, `role`).
    - Com um **Vínculo**, entra direto. Com mais de um, ou para o **Admin**, devolve as **Empresas** `ACTIVE` e um tíquete (`login_ticket`, por hash, 2 minutos, uso único); `POST /auth/login/tenant` troca o tíquete e a escolha pela **Sessão**.
    - Senha certa numa **Empresa** suspensa dá `403 TENANT_SUSPENDED`; indisponível, `503`.
    - Um novo login encerra a **Sessão** do cookie anterior.
  - **Arquivos:** `db/migration/autenticador/V6__login_ticket.sql`, `platform/auth/*`, `tenant/user/*`, testes
  - **Conceito:** o login que lê dois bancos; o tíquete como comprovante entre dois passos.
  - **Aceite:** o **Gestor** entra direto na **Empresa** dele; o **Admin** vê a "Plataforma" e as **Empresas** `ACTIVE`; o tíquete vencido ou reusado é recusado; a suspensa dá `TENANT_SUSPENDED` só com a senha certa; o segundo login encerra a primeira **Sessão**. (RF-01, RN-03, RN-06)
  - **Verificar:** o teste de integração; `curl` nos dois passos

- [x] **T4.2: A Empresa vem do JWT**
  - **O que:**
    - `JwtTenantResolver` (a **Empresa** da *claim*) no lugar do `HeaderTenantResolver` e do `NoTenantResolver`, que saem.
    - O `TenantFilter` entra na cadeia do Spring Security, depois da autenticação (P7).
    - Uma **Sessão** sem **Empresa** (a "Plataforma") numa rota de **Empresa** continua dando `400 TENANT_REQUIRED`.
  - **Arquivos:** `tenancy/*`, `shared/security/SecurityConfig.java`, testes
  - **Conceito:** a ordem dos filtros e por que errar nela quebra o isolamento em silêncio; inversão de dependência (o `TenantResolver` trocado sem mexer no `TenantFilter`).
  - **Aceite:** um header `X-Tenant-ID` enviado de propósito é ignorado; sem **Sessão**, rota de **Empresa** dá `401`; o `TenantFilter` encontra a **Empresa** do token. (Isolamento, ADR 0011)
  - **Verificar:** o teste de integração

- [x] **T4.3: Os testes e o dev passam a fazer login**
  - **O que:**
    - O `AbstractIntegrationTest` ganha o login de verdade: cria a **Empresa**, o **Gestor** (aceitando o **Convite** pelo Mailpit) e guarda o cookie e o `XSRF-TOKEN` por **Empresa**, uma vez por classe (o Argon2 e o tempo mínimo custam a cada login).
    - Os `*IT` existentes trocam o header pelo login.
    - O `DemoTenantsInitializer` cadastra um **Gestor** em cada **Empresa** de demonstração por **Convite** (P6).
    - O `docs/scripts/login.sh` cobre o login na **Empresa**.
    - `CLAUDE.md` e os comentários que citam o header são atualizados.
  - **Arquivos:** `src/test/**`, `platform/dev/DemoTenantsInitializer.java`, `docs/scripts/login.sh`, `CLAUDE.md`
  - **Conceito:** fixtures de teste caras e como reaproveitá-las sem acoplar testes entre si.
  - **Aceite:** `./mvnw verify` verde, sem nenhum `X-Tenant-ID` no código; no `dev`, o fluxo **Convite** → senha → login → **Check-in** funciona por `curl`. (todos os RF já entregues, Isolamento)
  - **Verificar:** `./mvnw verify`; `grep -r X-Tenant-ID src` vazio; o script no `dev`

## Fase 5: Usuários da Empresa e Perfis
Ao fim desta fase: o **Gestor** administra a equipe, e cada **Perfil** só faz o que a matriz permite.

- [x] **T5.1: Equipe da Empresa: cadastrar, listar e reenviar Convite**
  - **O que:**
    - `POST /users` (**Operador** ou **Consultor**) com os casos da RN-11 e a RN-02. O **Consultor** existente ganha o **Vínculo** sem **Convite**.
    - `GET /users`, com o **Admin** marcado como "Admin da plataforma".
    - `POST /users/{id}/invitation` (reenviar, invalidando o anterior).
    - Tempo mínimo de resposta no cadastro.
  - **Arquivos:** `tenant/user/*`, `platform/auth/*`, testes
  - **Conceito:** a mesma ordem "segura na falha" da T3.2, agora com o **Consultor** em várias **Empresas**.
  - **Aceite:** **Operador** novo recebe o **Convite**; **Consultor** de outra **Empresa** ganha o **Vínculo** sem **Convite** e entra com a senha dele; um **Operador** ativo de outra **Empresa** dá `500`; o reenvio invalida o link anterior. (RF-08, RF-09, RN-02, RN-11, RN-12, RN-19)
  - **Verificar:** o teste de integração; Mailpit

- [x] **T5.2: Mudar Perfil e revogar Vínculo**
  - **O que:**
    - `PUT /users/{id}/role` e `DELETE /users/{id}/membership`, com a ordem da RN-19: encerram as **Sessões** e, na revogação, apagam o **Vínculo** no autenticador primeiro; depois mudam o `tenant_user` (na revogação, `active = false`; nunca apagado).
    - Recusas: mudar para **Operador** um **Consultor** com outra **Empresa** (RN-02); o **Gestor** mexer no **Admin**; o **Gestor** mexer em outro **Gestor** (só o **Admin**, RN-09).
    - `WARN` no encerramento de **Sessões**.
  - **Arquivos:** `tenant/user/*`, `platform/auth/*`, testes
  - **Conceito:** revogação imediata na prática; a ordem "segura na falha" com uma falha simulada.
  - **Aceite:** o **Operador** revogado recebe `401` **na próxima requisição**; o promovido entra de novo com o **Perfil** novo; com uma falha simulada entre os dois bancos, nenhuma **Sessão** fica com o **Perfil** antigo; as **Estadias** do revogado continuam com o nome dele. (RF-09, RN-08, RN-09, RN-10, RN-16, RN-19)
  - **Verificar:** o teste de integração

- [x] **T5.3: A matriz de permissões em toda a API**
  - **O que:** `@PreAuthorize` nos controllers de **Unidades**, **Tabela de preços**, **Estadias**, **Usuários** e plataforma, conforme a RN-14 (P4), com `403 ACCESS_DENIED`. O **Admin** numa **Empresa** tem os poderes do **Gestor**.
  - **Arquivos:** `tenant/**/*Controller.java`, `platform/*Controller.java`, `shared/security/*`, testes
  - **Conceito:** autorização por papel; *method security*; o OWASP *Authorization Testing Automation*: a matriz vira dados, e os testes são gerados dela.
  - **Aceite:** um teste parametrizado percorre a matriz inteira (**Perfil** × ação) e confere `2xx` onde é permitido e `403` onde não é; uma mutação (tirar um `@PreAuthorize`) faz o teste falhar. (RF-11, RN-14)
  - **Verificar:** `./mvnw verify`

- [x] **T5.4: O Operador e as suas Unidades**
  - **O que:**
    - Migration `operator_unit` (`user_id`, `unit_id`, chaves estrangeiras) e `PUT /users/{id}/units`.
    - O **Operador** só alcança as **Unidades** dele: as listas filtram, e uma **Unidade** ou **Estadia** alheia responde `404`, como uma inexistente.
  - **Arquivos:** `db/migration/tenant/V7__operator_unit.sql`, `tenant/user/*`, `tenant/unit/*`, `tenant/pricing/*`, `tenant/stay/*`, testes
  - **Conceito:** autorização por dado (*object-level*, o BOLA do OWASP) dentro da **Empresa**; por que `404` e não `403`.
  - **Aceite:** o **Operador** vê e opera só as **Unidades** dele; sem **Unidade**, listas vazias; a **Unidade** alheia dá `404` com o mesmo corpo de uma inexistente. (RF-10, RN-15)
  - **Verificar:** o teste de integração

## Fase 6: Quem fez, Admin nas Empresas e prova de isolamento
Ao fim desta fase: as **Estadias** dizem quem fez, o **Admin** atua nas **Empresas** com rastro, e o teste de isolamento cobre o token.

- [x] **T6.1: Quem fez o Check-in e o Checkout**
  - **O que:** migration com `check_in_by` e `check_out_by` na `stay` (chave estrangeira para `tenant_user`, nulas nas **Estadias** antigas); o **Check-in** e o **Checkout** gravam o **Usuário** da **Sessão**; a resposta da **Estadia** traz os nomes.
  - **Arquivos:** `db/migration/tenant/V8__stay_by.sql`, `tenant/stay/*`, testes
  - **Conceito:** chave estrangeira dentro do mesmo banco (o ganho da ADR 0013).
  - **Aceite:** a **Estadia** mostra "Check-in por" e "Checkout por"; depois da revogação, o nome continua. (RF-12, RN-17)
  - **Verificar:** `curl` no **Check-in** e no `GET /stays/{id}`

- [x] **T6.2: O Admin dentro das Empresas**
  - **O que:** na primeira **Sessão** do **Admin** numa **Empresa**, o `tenant_user` dele é criado (`platform_admin = true`); ele age como **Gestor**; aparece marcado na lista; o **Gestor** não o revoga nem muda o **Perfil** dele.
  - **Arquivos:** `platform/auth/*`, `tenant/user/*`, testes
  - **Conceito:** transparência e rastro como compensação ao privilégio amplo (ADR 0014).
  - **Aceite:** o **Admin** faz um **Check-in** numa **Empresa** e a **Estadia** mostra o nome dele; a lista do **Gestor** o mostra marcado; o **Gestor** tentando revogá-lo dá `403`. (RN-16, ADR 0014)
  - **Verificar:** o teste de integração

- [x] **T6.3: Isolamento com o token**
  - **O que:** o `TenantIsolationIT` ganha os casos do token:
    - a **Sessão** da `iso-a` com `X-Tenant-ID: iso-b` continua na `iso-a`;
    - um JWT da `iso-a` com a *claim* de **Empresa** trocada para `iso-b` (e a assinatura original) dá `401`;
    - um **Gestor** da `iso-a` não alcança **Usuários** da `iso-b`;
    - o **Consultor** com duas **Empresas** só enxerga a da **Sessão**.
  - **Arquivos:** `src/test/java/com/myparking/api/TenantIsolationIT.java`
  - **Conceito:** a assinatura como garantia do isolamento; o OWASP *Authorization Testing Automation* aplicado entre **Empresas**.
  - **Aceite:** os novos casos passam; uma mutação (o resolver voltando a ler o header) faz o teste falhar. (Isolamento, ADR 0011)
  - **Verificar:** `./mvnw verify`

## Para estudar (apresentação do PDI)
Tópicos que o Gustavo marcou para estudar antes de apresentar.

(vazio)

## Rastreabilidade

| Requisito | Tarefas |
|---|---|
| RF-01 | T2.1, T4.1 |
| RF-02 | T2.2 |
| RF-03 | T2.2 |
| RF-04 | T3.3 |
| RF-05 | T3.3 |
| RF-06 | T3.3 |
| RF-07 | T3.2 |
| RF-08 | T5.1 |
| RF-09 | T5.1, T5.2 |
| RF-10 | T5.4 |
| RF-11 | T5.3 |
| RF-12 | T6.1 |
| RF-13 | T2.3 |
| RF-14 | T1.3 |
| RN-01 | T1.3 |
| RN-02 | T5.1, T5.2 |
| RN-03 | T2.1, T2.4, T4.1 |
| RN-04 | T2.4 |
| RN-05 | T2.4, T3.2, T3.3, T5.1 |
| RN-06 | T4.1 |
| RN-07 | T2.1, T2.2 |
| RN-08 | T2.2, T3.3, T5.2 |
| RN-09 | T5.2 |
| RN-10 | T5.2 |
| RN-11 | T3.2, T5.1 |
| RN-12 | T3.1, T3.2, T3.3, T5.1 |
| RN-13 | T1.2 |
| RN-14 | T2.3, T5.3 |
| RN-15 | T5.4 |
| RN-16 | T5.2, T6.2 |
| RN-17 | T6.1 |
| RN-18 | T1.3 |
| RN-19 | T3.2, T5.1, T5.2 |
| Isolamento | T4.2, T4.3, T6.3 |

## Registro de implementação
(preenchido por /implementar: data, tarefa, resumo, commit)

> O hash de cada tarefa entra no commit da tarefa seguinte (evita um commit só para o hash, como no plano 002).

- **2026-12-14, T1.1** (commit c025d9f):
  - Spring Security entrou com o starter `spring-boot-starter-security-oauth2-resource-server`, o nome novo no Boot 4; o antigo, `spring-boot-starter-oauth2-resource-server`, está deprecated (conferido no POM publicado no Maven Central).
  - A `SecurityFilterChain` libera tudo e desliga sessão HTTP, formulário, HTTP Basic, logout padrão e *request cache*. O CSRF fica desligado até a T2.3, quando o cookie passa a existir.
  - `JwtProperties` valida o `JWT_SECRET` na subida: presente, Base64 e com pelo menos 32 bytes (RFC 8725, seção 3.5).
  - **Adiantado da T2.1/T2.2:** o `JwtEncoder` e o `JwtDecoder` (só HS256, com `iss` e `aud` conferidos) já existem em `JwtConfig`. Com um `JwtDecoder` próprio, o Spring Boot não cria o usuário em memória com senha gerada (o log não tem "generated security password").
  - Verificação: 236 testes unitários (8 novos da `JwtPropertiesTest`) e 47 de integração verdes, sem mudar nenhum teste existente além de passar a chave ao `AbstractIntegrationTest`.

- **2026-12-14, T1.2** (commit 2a67593):
  - `PasswordConfig`: `DelegatingPasswordEncoder` com o Argon2id (`m=19456 KiB, t=2, p=1`), o mínimo do OWASP Password Storage Cheat Sheet. O padrão do Spring (`defaultsForSpringSecurity_v5_8`, 16 MiB) fica abaixo desse mínimo. BouncyCastle `bcprov-jdk18on` 1.87, com versão fixa no `pom.xml`, porque o Spring Boot não a gerencia.
  - **Decisão nova (segue o NIST, que já é a base da ADR 0016):** a senha é normalizada em NFC antes do hash e antes de contar os caracteres (SP 800-63B-4, 3.1.1.2). Sem isso, "é" digitado em outro teclado não conferiria.
  - `PasswordPolicy` (RN-13):
    - conta por *code point*;
    - o espaço é aceito, mas não conta como caractere especial;
    - "É" conta como maiúscula.
  - **Lista de senhas comuns:** `security/common-passwords.txt`, com 11.145 senhas de 15 a 64 caracteres do SecLists (MIT; as listas NCSC 100k e xato 1M), em minúsculas. A comparação usa a senha inteira, sem diferenciar maiúsculas, como pede o NIST.
  - **Decisão nova:** a senha também não pode ser igual ao e-mail do próprio Usuário, inteiro ou só a parte antes do @. É uma "palavra do contexto" do NIST. O nome do serviço sozinho ("myparking") já fica abaixo dos 15 caracteres.
  - Os erros saem como `400 VALIDATION_ERROR`, no formato `errors` da validação de campos, todos de uma vez, sem a senha.
  - Verificação: 18 testes novos (`PasswordConfigTest` e `PasswordPolicyTest`).

- **2026-12-14, T1.3** (commit fd976a2):
  - `V2__auth.sql` com `app_user`, `membership`, `user_session` e `tenant_status_history.changed_by`.
  - **Decisão nova (mesma RN-01, outro meio):** o e-mail é gravado já normalizado (sem espaços nas pontas e em minúsculas, com `Locale.ROOT`). Uma CHECK no banco garante isso, e um `UNIQUE` simples passa a valer como "sem diferenciar maiúsculas". O plano previa um índice de expressão sobre `lower(email)`. Assim as buscas usam o índice direto, e um e-mail fora do padrão gravado por fora da API é recusado.
  - **Acréscimo:** a coluna `user_session.revoke_reason` registra por que a Sessão foi encerrada (logout, troca de senha, revogação). Uma CHECK exige o motivo em toda Sessão encerrada e o proíbe nas ativas.
  - **Decisão nova:** `shared.id.UuidV7` gera o id do Usuário antes de gravar (RFC 9562, 5.7), porque esse id é gravado primeiro no banco da Empresa (RN-19). O `@UuidGenerator` do Hibernate só gera o id ao persistir. O `@Version` nulo faz o Spring Data tratar a entidade como nova (um `persist`, sem SELECT antes).
  - **Entidades:** só a `User` nesta tarefa. A `Membership` e a `Session` entram nas tarefas que as usam (T2.1 e T3.2). As tabelas já existem na V2.
  - **`AdminBootstrap`** (`ApplicationRunner`, o primeiro a rodar):
    - sem nenhum Admin e sem `ADMIN_EMAIL`, ou com uma senha fora da RN-13, a API não sobe;
    - a mensagem de erro lista as regras quebradas, nunca a senha;
    - um `ADMIN_EMAIL` que pertence a um Usuário comum é recusado;
    - com o Admin já criado, as variáveis são ignoradas.
  - **Verificação:**
    - 263 testes unitários e 52 de integração verdes. Os novos são o `UuidV7Test`, o `AdminBootstrapTest` e o `AdminBootstrapIT`, que testa as restrições do banco direto pelo JDBC.
    - No `dev`, a V2 rodou sobre o banco existente e o Admin nasceu com `{argon2}$argon2id$v=19$m=19456,t=2,p=1$...`.

- **2026-12-14, T2.1** (commit 405f9e4):
  - `POST /auth/login` para o Admin (Sessão "Plataforma"). O `DaoAuthenticationProvider` é criado dentro do `LoginService`, sem virar bean.
    - Conferido no código-fonte do Spring Security 7.0.7: para um e-mail inexistente, ele calcula o hash de uma senha falsa (`mitigateAgainstTimingAttack`).
    - Um `UserDetailsService` ou `AuthenticationManager` exposto como bean mudaria a configuração automática do Spring Security.
    - Um Usuário com o Convite pendente (sem hash) é tratado como inexistente: mesmo tempo, mesma resposta.
  - `user_session` com o vencimento fixo de 4 horas (`Session.DURATION`, D12). O JWT leva `iss`, `aud`, `sub`, `sid`, `role`, `iat` e `exp`, e `tenant` só nas Sessões de Empresa.
  - **Decisão nova:** o cookie se chama `__Host-session`. Com o prefixo `__Host-`, o navegador exige `Secure`, `Path=/` e nenhum `Domain`, e um subdomínio não consegue gravar outro cookie com o mesmo nome (OWASP Session Management Cheat Sheet).
  - **Achado:** o `Jwt.getIssuer()` do Spring converte o `iss` para URL e falha com "myparking". A RFC 7519 aceita texto simples, e o validador do Spring compara como texto. A leitura usa `getClaimAsString("iss")`.
  - O `LoginRequest` limita a senha a 256 caracteres (para ninguém mandar megabytes ao hash) e esconde os campos no `toString`. `/auth/**` entrou nas rotas sem Empresa do `TenantFilter`.
  - O helper de teste `call` passou a devolver os headers e a aceitar headers a mais (cookie e CSRF nas próximas tarefas).
  - Verificação: 268 testes unitários e 57 de integração verdes. O `LoginIT` cobre o cookie, a Sessão no banco, as claims sem dado sensível e as respostas iguais para senha errada, e-mail inexistente e Convite pendente.

- **2026-12-14, T2.2** (commit c498c58):
  - O Resource Server do Spring confere cada requisição nesta ordem: assinatura (só HS256), `exp`/`nbf`, `iss`, `aud` e, por último, a Sessão do `sid` (`ActiveSessionValidator`, sem ir ao banco se algo antes falhar).
    - A interface `SessionChecker` fica em `shared.security`, e o `SessionService` (em `platform.auth`) a implementa. Assim o `shared` não conhece o `platform` (inversão de dependência).
  - O `CookieBearerTokenResolver` lê só o cookie e ignora o header `Authorization`. Nas rotas de entrada (login e redefinição de senha), ignora também o cookie: quem volta com uma Sessão vencida precisa conseguir entrar.
  - 401 `UNAUTHENTICATED` e 403 `ACCESS_DENIED` saem no formato da API. Os handlers do Spring Security entregam a exceção ao `HandlerExceptionResolver`, o mesmo caminho do `TenantFilter`.
    - O motivo real do 401 vai só para o log: assinatura inválida, algoritmo `none`, `aud` inválido, vencido ou Sessão encerrada.
    - A exceção do 403 se chama `ActionNotAllowedException`, para não confundir com a `AccessDeniedException` do Spring.
  - O id do Usuário entra no MDC (`[user]`) depois da autenticação, por um filtro dentro da cadeia do Spring Security.
  - `GET /auth/me` e `POST /auth/logout` (204; encerra a Sessão com `LOGOUT` e apaga o cookie com `Max-Age=0`).
  - **Confirmado na prática (P7):** um token inválido numa rota de Empresa ainda recebe `400 TENANT_REQUIRED`, porque o `TenantFilter` roda antes da cadeia do Spring Security. A correção é a T4.2.
  - Verificação: 278 testes unitários e 69 de integração verdes. O `SessionIT` cobre:
    - o logout, com a cópia do cookie morrendo junto;
    - a Sessão encerrada direto no banco, recusada na requisição seguinte;
    - os tokens `alg: none`, com outra chave, com HS512, com uma claim alterada, vencido, com outra `aud` e com um `sid` inventado;
    - o token no header `Authorization`, que é ignorado;
    - o login com um cookie velho;
    - um cookie quebrado numa rota aberta.

- **2026-12-14, T2.3** (commit d9cad0b):
  - `/platform/**` exige `ROLE_PLATFORM_ADMIN`. Saíram o `PlatformKeyFilter`, a `myparking.platform.key`, o `PLATFORM_KEY` do `.env` e o `PLATFORM_KEY_INVALID`.
  - **Achado de segurança:** o Resource Server do Spring acrescenta sozinho uma exceção ao CSRF para toda requisição com bearer token (`BearerTokenRequestMatcher`), porque supõe o token no header `Authorization`. Com o token no cookie, toda requisição autenticada escaparia do CSRF.
    - O primeiro teste pegou: um POST sem o header deu 201.
    - A regra é trocada no `CsrfFilter` já montado, pelo `withObjectPostProcessor`. Não há opção no DSL para desligar a exceção. O `PlatformSessionIT` cobre o caso.
  - **Decisão nova:** o CSRF é exigido em requisições que alteram dados **e** levam o cookie da Sessão. Sem o cookie, não há credencial para forjar, e a requisição é anônima, recebendo 401 onde a Sessão é exigida. As rotas de entrada ficam fora: ainda não há Sessão, e o corpo JSON exige um preflight de CORS que a API não autoriza. Isso também mantém as rotas de Empresa funcionando até a T4.2.
  - O login e o `/auth/me` leem o token CSRF, que é diferido, para publicar o cookie `XSRF-TOKEN` (`Secure`, `SameSite=Strict`, sem `HttpOnly`). O logout o apaga.
  - **Achado:** o `Set-Cookie` posto pelo `ResponseEntity` substitui os que o Spring Security já gravou (o do CSRF). O cookie da Sessão passou a ser adicionado com `HttpServletResponse.addHeader`.
  - **Quem fez (RF-13):** o histórico de status grava `changed_by` e o devolve no detalhe da Empresa como `changedBy`.
    - Cadastrar, reprocessar, suspender e reativar gravam o Admin, vindo do `sub` do JWT.
    - O fim do provisionamento (ACTIVE e FAILED) grava nulo (`Tenant.SYSTEM`).
    - As Empresas de demonstração do `dev` também gravam nulo.
  - `docs/scripts/login.sh`: as funções `login`, `login_admin`, `api` e `logout` com o `curl`. A senha vai pelo stdin, e o `X-XSRF-TOKEN` é lido do arquivo de cookies. Testado no `dev`:
    - login: 200;
    - POST sem CSRF: 403;
    - POST com CSRF: 404, porque o id não existe;
    - logout: 204;
    - depois do logout: 401.
  - **Testes:** o `AbstractIntegrationTest` usa uma Sessão de Admin, com CSRF, nas chamadas a `/platform`, e entra de novo se ela tiver sido encerrada.
  - **Verificação:** 273 testes unitários e 75 de integração verdes. O `PlatformSessionIT` é novo e cobre:
    - sem Sessão: 401;
    - sem o header CSRF, ou com o valor errado: 403;
    - leitura sem o CSRF;
    - logout sem o CSRF: 403;
    - um token assinado com outro Perfil: 403;
    - `changedBy` no histórico.

- **2026-12-14, T2.4** (commit 77a44a0):
  - `V3__login_failure.sql`: a chave é o SHA-256 do e-mail normalizado (CHECK de 32 bytes); há contador, última falha e "bloqueado até".
  - **Decisão nova:** a janela de observação, um dos três parâmetros do OWASP Authentication Cheat Sheet, é de 15 minutos. As falhas contam como "seguidas" se a anterior foi há menos de 15 minutos; fora disso, a contagem recomeça.
  - Na quinta falha, o e-mail fica bloqueado por 15 minutos. Um login certo apaga a linha. As linhas vencidas são apagadas a cada falha registrada, sem tarefa agendada.
  - A contagem é atômica: um único `INSERT ... ON CONFLICT DO UPDATE ... RETURNING` pelo `JdbcClient`. Ler, somar e gravar pelo JPA perderia falhas simultâneas.
  - O bloqueio é conferido antes da senha. Bloqueado, nem a senha certa entra, e a resposta é a de senha errada.
  - **Logs:** `WARN` com o id do Usuário quando o e-mail existe e no bloqueio, nunca com o e-mail.
  - `MinimumResponseTime` (200 ms, `myparking.auth.minimum-response-time`):
    - vale também quando a ação lança exceção;
    - mede com `System.nanoTime()`, porque o `Clock` da aplicação anda de segundo em segundo;
    - fica pronto para a T3.2, a T3.3 e a T5.1.
  - **Verificação:** 276 testes unitários e 81 de integração verdes. O `LoginThrottleIT` cobre:
    - a sexta tentativa recusada mesmo com a senha certa;
    - o bloqueio de um e-mail inexistente;
    - 4 + 4 falhas separadas por um login certo não bloqueiam;
    - o bloqueio vencido;
    - nenhum e-mail em texto na tabela;
    - os tempos ≥ 200 ms, com diferença média menor que 50 ms entre senha errada e e-mail inexistente.
    
    Cada teste usa um Admin próprio, para o bloqueio não travar o login dos outros testes.

- **2026-12-14, T3.1** (commit a6acb33):
  - O Mailpit (`axllent/mailpit:v1.35`) entrou no `docker-compose.yml` (SMTP 1025, página 8025) e nos testes, como um terceiro container do `AbstractIntegrationTest`. Os testes leem os e-mails pela API HTTP dele (`/api/v1/search` e `/api/v1/message/{ID}`, conferidos no OpenAPI do Mailpit).
  - `spring-boot-starter-mail`. As propriedades `spring.mail.*` vêm de `MAIL_HOST`, `MAIL_PORT` (587), `MAIL_USERNAME` e `MAIL_PASSWORD`.
    - STARTTLS obrigatório fora do `dev` e dos testes.
    - Tempos máximos do SMTP de 5 s, 3 s e 5 s. Os padrões do JavaMail são infinitos, e a documentação do Spring Boot recomenda definir esses tempos.
  - **Decisão nova (nome):** a propriedade ficou `myparking.mail.front-url`, e não `myparking.front-url`, junto com `myparking.mail.from`. O record `MailSettings` valida as duas na subida:
    - o remetente é um endereço válido;
    - o front é absoluto e https (http só no localhost), sem usuário, query nem fragmento (OWASP: "Ensure that the URL is using HTTPS").
    
    O `EmailSender` recusa subir sem `MAIL_HOST`.
  - **Decisão nova:** o token vai no **fragmento** do link (`https://front/definir-senha#token=...`), não na query. O navegador não envia o fragmento a servidor nenhum: o token fica fora do log de acesso do front, de proxies e de CDNs, e também do `Referer`. O front o lê pelo JavaScript. Isso reforça o `Referrer-Policy: no-referrer` do D31.
  - **Logs:**
    - o assunto do e-mail, nunca o destinatário nem o corpo;
    - na falha, só os tipos dos erros, porque a mensagem do JavaMail pode trazer o endereço.
  - O envio é síncrono e a falha volta como `MailException`. A T3.2 e a T3.3 decidem o que fazer com ela. Na T3.3, o envio síncrono pode passar dos 200 ms do tempo mínimo e reabrir a diferença de tempo.
  - **Testes:** a rota `/platform/test/mail`, só dos testes, envia um e-mail com link.
    - O `MailIT` confere o link do front da configuração.
    - Um POST escrito à mão num socket, com `Host: evil.com` e `X-Forwarded-Host: evil.com`, não muda o link. O cliente HTTP do Java não deixa trocar o `Host`, que é um header "restrito".
  - **Verificação:** 296 testes unitários e 83 de integração verdes. No `dev`, a API sobe com o Mailpit, e a página `localhost:8025` responde. O primeiro e-mail real do `dev` vem na T3.2 (P6).

- **2026-12-14, T3.2** (commit f529be2):
  - **Migrations:**
    - Empresa: `V6__tenant_user.sql`. O id é o mesmo do Usuário no autenticador. Tem CHECKs de nome, e-mail em minúsculas e Perfil (`MANAGER`, `OPERATOR`, `CONSULTANT`), e um índice único no e-mail.
    - Autenticador: `V4__password_token.sql`. Tem um id próprio, o hash SHA-256 do token (único, 32 bytes), a finalidade `INVITE` ou `RESET`, o vencimento e o `used_at`, que marca o uso único.
  - **Decisão nova:** o token tem um id próprio (UUID v7), e o hash fica como coluna única. Um `byte[]` como `@Id` do JPA compara por referência.
  - `PasswordTokens.issue`:
    - 32 bytes do `SecureRandom`, em Base64url;
    - SHA-256 no banco. Hash rápido é o certo para um segredo aleatório de 256 bits (OWASP); o Argon2 é para senhas escolhidas por pessoas;
    - emitir um novo token marca os anteriores da mesma finalidade como usados, e assim o reenvio invalida o link anterior.
  - `UserRegistrationService` segue a ordem da RN-19:
    1. confere o e-mail no autenticador;
    2. grava no banco da Empresa com `TenantContext.callAs(slug, ...)`, um método novo que não troca de uma Empresa para outra na mesma thread;
    3. grava Usuário, Vínculo e token numa transação do autenticador, com `TransactionTemplate`, porque o `@Transactional` não vale numa chamada dentro do mesmo bean;
    4. envia o Convite.
    
    Tudo dentro do tempo mínimo. Ele já serve para o Gestor cadastrar Operadores (T5.4).
  - **Decisão nova:** se o e-mail do Convite falhar, a resposta é `503 INVITE_NOT_SENT`, dizendo que o cadastro foi feito e que é preciso reenviar o Convite. O reenvio chega na T5.4, e o Admin também poderá fazê-lo com os poderes de Gestor (RN-16).
  - **E-mail já usado:**
    - a `ConcealedConflictException` responde exatamente como um `500` inesperado;
    - o `GlobalExceptionHandler` registra `WARN` sem stack trace, com o motivo e o id do Usuário, nunca o e-mail;
    - também vale para o e-mail do Admin.
  - Uma Empresa que não está ACTIVE dá `409 TENANT_STATUS_CONFLICT`.
  - **Testes:** o `ManagerRegistrationIT` tem 6 testes. Um deles simula a falha no meio com um gatilho no `app_user` do autenticador, criado pelo dono das tabelas: o banco da Empresa grava e o autenticador recusa. A nova tentativa reaproveita o mesmo id, sem duplicar nada.
  - **Achado:** o `LoginIT` exigia `Max-Age=14400` exato. Com o tempo mínimo da T2.4, o relógio às vezes vira um segundo entre criar a Sessão e montar o cookie. O teste passou a aceitar de 14390 a 14400; o cookie continua vencendo junto com a Sessão.
  - **Verificação:**
    - 300 testes unitários (o `TenantContextTest` é novo) e 89 de integração verdes;
    - no `dev`: a V4 foi aplicada no autenticador e a V6 nas Empresas; o cadastro de um Gestor na `demo-b` deu 201, e o Convite chegou ao Mailpit; o mesmo e-mail de novo deu 500, com o `WARN` sem stack trace.
    
    O Gestor "Gestor Dev" ficou no banco do `dev`, com o Convite pendente.

- **2026-12-14, T3.3** (commit af60ab1):
  - `V5__password_reset_request.sql`: uma linha por pedido, com o SHA-256 do e-mail. Vale também para os e-mails inexistentes; contar só os que existem revelaria quais existem.
  - **O limite de 3 por hora registra antes e conta depois.** Dois pedidos simultâneos podem os dois ficar sem e-mail, mas nunca os dois enviar além do limite. A falha é para o lado seguro, sem trava.
  - **Decisão nova:** o e-mail de redefinição sai em segundo plano (`applicationTaskExecutor`, com o MDC copiado para o `requestId` seguir no log).
    - Era o risco anotado na T3.1: enviado na própria requisição, o tempo do SMTP só entraria no caminho do e-mail existente e reabriria a diferença de tempo.
    - Medido no `dev`, fora do aquecimento: cerca de 205 ms nos dois casos.
    - O Convite (T3.2) continua síncrono: quem cadastra precisa saber da falha, e o Admin é de confiança.
  - **`POST /auth/password-reset`:** `202`, sempre com "Se o e-mail estiver cadastrado, você receberá um link.".
  - **`POST /auth/password-reset/confirm`** serve ao Convite e à redefinição; responde `204`.
    - O token é buscado com `SELECT ... FOR UPDATE`: dois usos simultâneos esperam um pelo outro.
    - A senha nova é conferida antes de consumir o token: uma senha fraca devolve os erros, e o link continua valendo.
    - Inexistente, usado ou vencido dão a mesma recusa, `400 INVALID_PASSWORD_LINK`.
    - Ao definir a senha, todos os links abertos do Usuário caem.
    - A redefinição encerra todas as Sessões (`PASSWORD_RESET`).
  - **Decisão nova:** definir a senha pelo link tira o bloqueio por tentativas. Quem usa o link provou ser o dono do e-mail, a saída que o OWASP sugere para o bloqueio provocado por terceiros.
  - **`PUT /auth/password`** exige Sessão e CSRF e responde `204`.
    - A senha atual errada dá `400 WRONG_CURRENT_PASSWORD`, e não `401`, porque a Sessão continua válida.
    - **Decisão nova:** errar a senha atual conta no bloqueio por tentativas (RN-04). Senão, uma Sessão roubada testaria senhas sem limite.
    - A troca encerra as outras Sessões (`PASSWORD_CHANGED`), menos a atual.
  - **Testes:** o `PasswordIT` tem 8 testes:
    - o Convite serve uma vez, e uma senha fraca não gasta o link;
    - a redefinição encerra as duas Sessões, e a senha nova funciona;
    - link vencido e link inexistente dão a mesma recusa;
    - para um e-mail inexistente, a mesma resposta, ≥ 200 ms e nenhum e-mail;
    - o quarto pedido não envia nada;
    - a redefinição tira o bloqueio;
    - a troca mantém a Sessão atual e encerra a outra;
    - a troca sem Sessão dá 401, e sem CSRF dá 403.
    
    O `insertAdmin` e o `mailCountTo` foram para a base.
  - **Verificação:**
    - 300 testes unitários e 97 de integração verdes;
    - no `dev`: a V5 foi aplicada; o e-mail chegou ao Mailpit; um token inválido deu 400; os logs não têm e-mail nem token, só ids.

- **2026-12-14, T4.1** (commit c0b744b):
  - `V6__login_ticket.sql` no autenticador: só o SHA-256 do tíquete (32 bytes, único), o Usuário, o vencimento (2 minutos) e o `used_at`. As linhas vencidas são apagadas a cada tíquete emitido.
  - O gerador e o hash dos segredos foram para `shared.security.SecretTokens`, usado pelos links de senha e pelo tíquete.
  - **O primeiro passo (`POST /auth/login`)** responde sempre `200`:
    - com uma opção só, abre a Sessão e devolve o cookie, como antes;
    - com várias, devolve `{ticket, expiresAt, platform, tenants: [{slug, name}]}`, sem cookie de Sessão. O front distingue pelo campo `ticket`. É o desenho do `stateToken` da Okta: um comprovante curto e de uso único entre os passos do login.
  - **O segundo passo (`POST /auth/login/tenant`)** recebe `{ticket, tenant}`, com `tenant` nulo para a "Plataforma".
  - **Decisão nova:** o segundo passo confere a escolha de novo, em vez de confiar na lista do primeiro. Um Vínculo revogado ou uma Empresa suspensa nesses 2 minutos já valem.
  - **Decisão nova:** uma escolha recusada não gasta o tíquete. O tíquete é gasto na mesma transação que abre a Sessão (`Propagation.MANDATORY`), e a recusa desfaz tudo. Assim, quem escolheu uma Empresa suspensa ainda pode escolher outra dentro dos 2 minutos.
  - **Recusas do segundo passo:**
    - tíquete inexistente, vencido ou usado: a mesma resposta, `401 INVALID_LOGIN_TICKET`. É `401` porque a saída é entrar de novo, e o front já leva o `401` ao login (D26);
    - Empresa fora das opções, exista ela ou não: o mesmo `403 ACCESS_DENIED`. O slug pedido não vai para o log;
    - "Plataforma" pedida por quem não é Admin: `403 ACCESS_DENIED`.
  - **Decisão nova:** o Admin sem nenhuma Empresa ACTIVE entra direto na "Plataforma", porque é a única opção (RN-06: "com uma só, entra direto").
  - **Decisão nova:** sem nenhuma Empresa ACTIVE entre os Vínculos, quem acertou a senha recebe a situação: a suspensa primeiro (`403 TENANT_SUSPENDED`), senão `503 TENANT_UNAVAILABLE`. Uma Empresa indisponível só nesta instância também dá `503`.
  - O Perfil vem do `tenant_user`, lido só no banco da Empresa que vai abrir (`TenantContext.callAs`). O JWT leva `tenant` (o slug) e `role` (o Perfil).
  - **Desvio do plano:** o nome não vai no JWT. As claims ficam só com ids e o Perfil, a regra da T2.1, porque o token não é cifrado. O nome continua no banco da Empresa.
  - **Decisão nova:** um Vínculo sem cadastro ativo na Empresa recebe a recusa de senha errada (`401`), com um `WARN` de inconsistência. A RN-19 não deveria deixar isso acontecer.
  - **Adiantado da T6.2:** na primeira vez que o Admin entra numa Empresa, o `tenant_user` dele é criado ("Admin da plataforma", `MANAGER`, `platform_admin = true`).
    - Sem isso, a T6.1 (a chave estrangeira do "quem fez") quebraria o Check-in do Admin até a T6.2.
    - Na Sessão de Empresa, o JWT do Admin leva `role = MANAGER` e não acessa `/platform`, porque a Sessão vale para uma Empresa só (RN-06). A lista marcada e as proteções continuam na T6.2.
  - **Novo login encerra a Sessão anterior (D35):** o login e o segundo passo leem o cookie que veio na requisição e encerram a Sessão dele com `NEW_LOGIN`. Trocar de Empresa, portanto, encerra a da Empresa anterior.
    - O cookie velho só conta se o token for válido de verdade. Ele passa pelo mesmo `JwtDecoder` das rotas: assinatura, vencimento e Sessão ativa.
    - Sem essa conferência, alguém mandaria no cookie um token inventado com o `sid` de outra pessoa, e o próprio login dele encerraria a Sessão alheia.
  - `TENANT_SUSPENDED` virou a `TenantSuspendedException`, usada pelo `TenantFilter` e pelo login.
  - **Risco aceito:** a redefinição de senha não invalida um tíquete já emitido. Ele vale no máximo 2 minutos e só foi emitido para quem acertou a senha antiga.
  - **Testes:**
    - o login dos testes escolhe a "Plataforma" quando o Admin recebe a escolha;
    - o `LoginIT` passou a fazer os dois passos;
    - o `TenantLoginIT` é novo e tem 7 testes:
      - o Gestor cadastrado pelo Admin aceita o Convite e entra direto, com `tenant` e `role` no JWT e a Sessão gravada com a Empresa;
      - o Admin vê a "Plataforma" e as Empresas ACTIVE, mas não a suspensa; entra numa Empresa (o cadastro dele nasce) e depois na "Plataforma";
      - o Consultor com duas Empresas: as três recusas não gastam o tíquete, a Empresa alheia e a inexistente dão a mesma resposta, e o tíquete serve uma vez;
      - o tíquete vencido e o inventado dão a mesma recusa, e só o hash está no banco;
      - a Empresa suspensa só aparece para a senha certa;
      - o segundo login com o cookie do primeiro encerra a primeira Sessão (`NEW_LOGIN`);
      - um Vínculo sem cadastro ativo na Empresa não entra.
  - `docs/scripts/login.sh`: a função `choose` faz o segundo passo. O tíquete fica numa variável do shell e não aparece na tela.
  - **Verificação:**
    - 300 testes unitários e 104 de integração verdes;
    - no `dev`, a V6 foi aplicada. O `login_admin` recebeu a escolha ("Plataforma", Demo A e Demo B), e o `choose demo-a` abriu a Sessão como `MANAGER`, com o cadastro do Admin criado na Demo A. O tíquete reusado deu 401. O novo login na "Plataforma" encerrou a Sessão da Demo A com `NEW_LOGIN`. O log não tem JWT, tíquete nem e-mail.

- **2026-12-14, T4.2** (commit ce099c8):
  - O `JwtTenantResolver` lê a claim `tenant` do JWT já conferido, no `SecurityContextHolder`. Saíram o `HeaderTenantResolver` e o `NoTenantResolver`. O `X-Tenant-ID` não existe mais em perfil nenhum.
  - **O `TenantFilter` entrou na cadeia do Spring Security (P7)**, depois do `AuthorizationFilter`, o último filtro dela. A ordem passou a ser: `RequestIdFilter` → token e Sessão → autorização → `TenantFilter` → controller.
    - Depois da autorização, e não logo depois da autenticação, como o plano dizia: sem Sessão, a resposta é `401` antes de qualquer conversa sobre Empresa (o aceite "sem Sessão, rota de Empresa dá `401`").
    - O Spring Boot registra no Tomcat todo bean que é um `Filter`. Um `FilterRegistrationBean` desligado (`TenantFilterRegistration`) impede que ele rode duas vezes, a forma que a documentação do Spring Security recomenda para um filtro que é bean.
  - **Decisão nova: a API ficou fechada por padrão.** A autorização passou de `anyRequest().permitAll()` para `anyRequest().authenticated()`. Só as rotas de entrada (login, escolha da Empresa e redefinição de senha) e o `/error` ficam abertos. Uma rota nova nasce protegida, e uma rota inexistente sem Sessão dá `401`, sem revelar que não existe.
  - Numa Sessão "Plataforma", a rota de Empresa continua dando `400 TENANT_REQUIRED`. Uma Empresa suspensa com a Sessão aberta dá `403 TENANT_SUSPENDED` na requisição seguinte, porque o status continua lido a cada requisição.
  - **Testes:**
    - O `AbstractIntegrationTest` passou a abrir uma Sessão do Admin em cada Empresa usada, com o login de dois passos, e a guardá-la por execução. O Admin tem os poderes do Gestor numa Empresa (RN-16). Os `*IT` existentes não mudaram: o parâmetro `tenant` do `call` agora escolhe a Sessão, e não um header.
    - A troca do Admin pelo Gestor, que aceita o Convite pelo Mailpit, continua na T4.3.
    - O `TenantFilterTest` usa um resolver de teste que lê um atributo da requisição.
    - O `JwtTenantResolverTest` é novo (5 testes): a claim vale; o header e o parâmetro são ignorados; a Sessão "Plataforma" e a requisição anônima ficam sem Empresa.
    - O `TenantFromTokenIT` é novo (6 testes):
      - o `TenantFilter` acha a Empresa do token;
      - o `X-Tenant-ID: token-b` enviado de propósito numa Sessão da `token-a` é ignorado;
      - sem Sessão, `401`, mesmo com o header;
      - a Sessão "Plataforma" dá `400 TENANT_REQUIRED`;
      - uma rota inexistente sem Sessão dá `401`;
      - a suspensão vale na requisição seguinte de uma Sessão aberta.
    - O `SessionIT` confere que um cookie quebrado numa rota de Empresa dá `401`; antes da T4.2, dava `400`.
  - **Verificação:**
    - 304 testes unitários e 111 de integração verdes;
    - no `dev`, sem Sessão e com `X-Tenant-ID: demo-a`: `401`. Na "Plataforma": `400 TENANT_REQUIRED`. Na `demo-a` com `X-Tenant-ID: demo-b`: `200` com `"tenantSlug":"demo-a"`. O MDC mostra `[demo-a]` e o id do Usuário.

- **2026-12-14, T4.3** (commit eef005f):
  - **Testes:** o `AbstractIntegrationTest` cadastra um Gestor em cada Empresa usada (`gestor@<slug>.test`) pelo caminho real.
    1. O Admin o cadastra pelo `POST /platform/tenants/{id}/managers`.
    2. O link do Convite é lido no Mailpit.
    3. A senha é definida pelo `POST /auth/password-reset/confirm`.
    4. O Gestor faz o login.
    
    O cookie e o `XSRF-TOKEN` ficam guardados por Empresa. Os `*IT` existentes não mudaram: o `tenant` do `call` escolhe a Sessão do Gestor (na T4.2, era a do Admin).
  - **Desvio do plano:** a Sessão fica guardada por Empresa durante a execução inteira, e não "uma vez por classe". Na prática dá no mesmo, porque cada classe cria Empresas com slugs só dela; e se uma classe encerrar a Sessão, a próxima chamada entra de novo.
  - **`dev` (P6):** o `DemoTenantsInitializer` convida um Gestor em cada demo ACTIVE (`gestor@demo-a.myparking.local` e `gestor@demo-b.myparking.local`), se o e-mail ainda não existir. O link vai para o Mailpit, e a senha é definida por quem for usar a demo.
    - **Ordem dos runners:** a ordem entre os `ApplicationRunner` não estava definida. Agora o `AdminBootstrap` vem primeiro, as migrations das Empresas (`TenantMigrationRunner`, `HIGHEST_PRECEDENCE + 10`) em seguida, e as demos por último, porque o cadastro do Gestor grava no banco da Empresa.
    - O log do cadastro diz "por o sistema" quando ninguém da Sessão o fez.
  - `docs/scripts/login.sh` já cobria o login na Empresa desde a T4.1 (`choose`). O `CLAUDE.md` ganhou uma linha sobre a autenticação, o script e o Mailpit.
  - **O aceite "`grep -r X-Tenant-ID src` vazio":** sobram duas ocorrências, de propósito, nos testes que provam que o header é ignorado (`JwtTenantResolverTest` e `TenantFromTokenIT`). A T6.3 acrescenta outra. Os comentários do código que citavam o header foram atualizados na T4.2. As análises, os planos e os ADRs antigos mantêm o texto da época.
  - **Verificação:**
    - 304 testes unitários e 111 de integração verdes, agora com Gestores de verdade;
    - no `dev`:
      - os dois Gestores das demos foram convidados na subida, com os links no Mailpit;
      - o fluxo inteiro passou com um Gestor separado ("Gestor Smoke", na `demo-a`), para não definir a senha dos Gestores das demos: cadastro 201 → Convite aceito 204 → login 200 (`MANAGER`, `demo-a`) → Unidade 201 → Tabela 200 → Check-in 201;
      - o log não tem JWT, token nem e-mail.
    
    No banco do `dev` ficaram o "Gestor Smoke", a Unidade "Smoke T4.3" e uma Estadia aberta (`SMK4T43`) na `demo-a`.

- **2026-12-14, T5.1** (commit 4887ac1):
  - **Rotas** (só para o Gestor, com `@PreAuthorize("hasRole('MANAGER')")` na classe, P4):
    - `POST /users`: o Gestor cadastra um Operador ou concede Vínculo a um Consultor;
    - `GET /users`: a equipe, por nome, com os desligados, o Admin marcado (`platformAdmin`) e o Convite pendente (`invitationPending`, lido no autenticador numa consulta só);
    - `POST /users/{id}/invitation`: reenvia o Convite (`204`), e o link anterior deixa de valer.
  - **Decisão nova (lacuna da análise, para a sua revisão):** a RN-02 vale entre Empresas, mas o Perfil mora no banco de cada uma (ADR 0013). Para conceder o Vínculo a um Consultor que já existe, a API precisaria ler o banco de OUTRA Empresa dentro da requisição, o que quebra o isolamento.
    - A `V7__membership_consultant.sql` marca no autenticador se cada Vínculo é de Consultor. É só o necessário para a RN-02, não o Perfil.
    - O Consultor existente ganha o Vínculo se todos os Vínculos dele forem de Consultor e nenhum for com esta Empresa. Qualquer outro caso dá o `500` da RN-11: o Admin, quem foi desligado de todas, o Gestor ou Operador de outra Empresa.
    - A T5.2 mantém a marca junto com a mudança de Perfil, no autenticador primeiro (RN-19).
    - Talvez mereça um adendo à ADR 0013.
  - **O Consultor existente:** o cadastro na Empresa é gravado primeiro, com o id que ele já tem. Uma sobra ativa com o mesmo id é reaproveitada. Um cadastro desligado nesta Empresa, ou o e-mail com outro id, dão o mesmo `500` (o recadastro continua melhoria futura, D15). Sem Convite: a senha continua a dele.
  - **Decisão nova:** o `POST /users` aceita só `OPERATOR` e `CONSULTANT`. Qualquer outro valor dá `400 VALIDATION_ERROR` no campo `role`. O Gestor vem do Admin, pela plataforma (RN-09).
  - **Decisão nova:** o reenvio do Convite de um Gestor é só do Admin (RN-09); para o Gestor, `403`. Reenviar para quem já definiu a senha dá `409 INVITATION_ALREADY_ACCEPTED`, que sugere o "Esqueci minha senha". Um id de outra Empresa dá `404 USER_NOT_FOUND`, como um inexistente.
  - A resposta do cadastro ganhou `invited`: `false` para o Consultor que só ganhou o Vínculo. Vale também na rota de Gestores da plataforma.
  - **Adiantado da T5.3:** o `@EnableMethodSecurity` e o tratamento do `AccessDeniedException` no `GlobalExceptionHandler`. O `@PreAuthorize` recusa dentro do Spring MVC com uma `AuthorizationDeniedException`, e sem esse tratamento o handler genérico de `Exception` responderia `500`. Agora é `403 ACCESS_DENIED`, igual às recusas da cadeia de filtros.
  - **Pacote:** o `TeamController` ficou em `platform.auth`, ao lado do `UserRegistrationService`, porque junta os dois bancos. Assim a dependência vai num sentido só (`platform.auth` → `tenant.user`).
  - **Testes:** o `TeamIT` é novo e tem 10 testes:
    - o Operador recebe o Convite;
    - o Consultor existente ganha o Vínculo sem Convite, e a senha dele vale nas duas Empresas;
    - o Operador de outra Empresa dá `500`, como Operador ou como Consultor;
    - o Consultor não ganha um segundo Vínculo na mesma Empresa;
    - o reenvio invalida o link anterior, e depois do aceite dá `409`;
    - um Usuário de outra Empresa dá `404`;
    - a lista mostra o Convite pendente e o Admin marcado, sem os Usuários da outra Empresa;
    - o Operador recebe `403` na equipe;
    - o Gestor não cadastra nem reconvida Gestores, e o Admin reconvida;
    - o cadastro leva pelo menos 200 ms.
    
    O `TenantLoginIT` grava a marca de Consultor nos Vínculos que cria.
  - **Verificação:** 304 testes unitários e 121 de integração verdes. O log tem só ids, nenhum e-mail.

- **2026-12-14, T5.2** (commit 709f1ec):
  - **Rotas:**
    - `PUT /users/{id}/role` responde `200` com o Usuário como ficou;
    - `DELETE /users/{id}/membership` responde `204`.
    
    As duas ficam no `TeamController`. As regras e a ordem entre os dois bancos ficam no novo `TeamService`.
  - **A ordem da RN-19:**
    - **Mudar o Perfil:**
      1. as Sessões do Usuário nesta Empresa são encerradas no autenticador (`ROLE_CHANGED`, com `WARN`);
      2. o Perfil muda no banco da Empresa.
    - **Revogar:**
      1. as Sessões e o Vínculo saem juntos, numa transação do autenticador;
      2. o cadastro é desligado no banco da Empresa (`active = false`, nunca apagado).
    - **Repetir o pedido termina o que caiu no meio.** Na revogação, um cadastro ainda ativo sem Vínculo só é desligado.
  - **Decisão nova, por princípio (o lado restritivo primeiro):** a marca de Consultor da T5.1 segue a mesma ordem.
    - Deixar de ser Consultor tira a marca antes do banco da Empresa.
    - Virar Consultor põe a marca só depois, num terceiro passo.
    - Assim uma queda nunca deixa um Operador marcado como Consultor, o que abriria a RN-02. No pior caso, um Consultor fica sem a marca, e o Vínculo extra é recusado até a mudança ser repetida.
  - **Recusas:**
    - O Consultor com outra Empresa não vira Operador nem Gestor: `409 ROLE_CHANGE_CONFLICT`. É uma decisão nova: não é segredo, porque quem pede é o Gestor que concedeu o Vínculo.
    - O cadastro do Admin não muda nem é revogado, por ninguém (RN-16): `403`.
    - Mexer num Gestor ou promover a Gestor é só do Admin (RN-09): `403`.
    - Um id desligado, inexistente ou de outra Empresa: `404 USER_NOT_FOUND`.
  - **O mesmo Perfil não muda nada:** não encerra Sessões, e a resposta é `200` com o Usuário como está.
  - **Testes:** o `TeamChangesIT` é novo e tem 6 testes:
    - o promovido perde a Sessão e volta com o Perfil novo, com o motivo `ROLE_CHANGED` gravado;
    - o revogado recebe `401` na próxima requisição e não entra mais, o cadastro fica desligado na lista, e revogar de novo dá `404`;
    - a RN-02 dá `409`;
    - o Gestor não mexe em Gestores nem no Admin, e o Admin muda um Gestor;
    - **duas quedas simuladas:** um gatilho no banco da Empresa recusa o `UPDATE`, posto pelo superusuário do container com o novo `tenantDatabaseAsSuperuser`, porque o login da Empresa não cria gatilhos.
      - Na mudança de Perfil: a Sessão antiga já caiu, a marca não foi posta, e repetir termina.
      - Na revogação: o Usuário já não entra, e repetir desliga o cadastro.
  - **Fica para a T6.1:** o aceite "as Estadias do revogado continuam com o nome dele". Hoje a Estadia ainda não grava quem fez o check-in (`check_in_by`). O que esta tarefa garante é a base disso: o cadastro nunca é apagado.
  - **Verificação:** 304 testes unitários e 127 de integração verdes. O log tem só ids. O teste ponta a ponta no `dev` fica para o fim da Fase 5, com as duas `V7` juntas.

- **2026-12-14, T5.3** (commit 6258dc2):
  - **Referências:** o OWASP *Authorization Testing Automation Cheat Sheet* e a doc de *Method Security* do Spring Security 7. O OWASP recomenda formalizar a matriz num arquivo "pivot" legível por gente e por programa e gerar dele os testes: quem está listado recebe o código de sucesso, quem não está recebe `403`. A doc do Spring diz que a anotação do método substitui a da classe e mostra as meta-anotações.
  - **Decisão nova, por princípio:** as expressões da RN-14 ficam em constantes, em `shared/security/Permissions`:
    - `MANAGER`;
    - `WORKS_THE_LOT` (Gestor e Operador, o check-in e o checkout);
    - `TENANT_MEMBER` (os três Perfis da Empresa, as leituras);
    - `PLATFORM_ADMIN`.
    
    Ficaram em constantes, e não em meta-anotações como `@IsManager`. Assim a rota continua com o `@PreAuthorize` conhecido, e a regra fica a um clique. As meta-anotações eram a alternativa.
  - **Decisão nova, o mesmo "seguro por padrão" da T4.2:** cada controller tem na classe o conjunto mais restrito (`MANAGER`), e só os métodos de leitura ou de pátio ampliam. Uma rota nova sem anotação nasce só para o Gestor. O `PlatformTenantController` ganhou o `PLATFORM_ADMIN` na classe, além da regra por URL do `SecurityConfig` (defesa em profundidade).
  - **Testes:** o `AuthorizationMatrixIT` é novo e lê `src/test/resources/authorization-matrix.json`. São 24 rotas × 5 Perfis: Gestor, Operador, Consultor, Admin numa Empresa e Admin na Plataforma.
    - **O status de cada caso:** quem está em `allowed` recebe o status de sucesso. Todos são `2xx`, menos o reprocessamento, que dá `409`, porque uma Empresa ACTIVE não reprocessa; o `409` prova que a autorização passou. Quem não está recebe `403`. A Sessão da Plataforma numa rota de Empresa recebe `400 TENANT_REQUIRED`, porque não tem Empresa.
    - **Duas checagens a mais:**
      - toda rota mapeada fora de `/auth` está na matriz, então uma rota nova sem linha quebra o build;
      - toda rota fora de `/auth` tem um `@PreAuthorize`, no método ou na classe.
    - **A mutação do aceite, feita e desfeita à mão:**
      - Tirar o `@PreAuthorize` da classe `UnitController` fez falhar 4 casos: Operador e Consultor criando e editando Unidade.
      - Tirar o da classe `PlatformTenantController` fez falhar a checagem de anotação. A matriz não percebe, porque a regra por URL ainda recusa: é a defesa em profundidade aparecendo no teste.
  - **Para estudar:** o `@PreAuthorize` roda quando o método do controller é chamado, depois do Spring MVC ler e validar o corpo (`@Valid`). Um Operador que manda um corpo inválido para `POST /units` recebe `400`, e não `403`. Revela só as regras de validação, a quem já tem Sessão na Empresa. Não mudei nada: fechar isso exigiria a regra por URL no `SecurityConfig`, longe do código. **Revisão do Gustavo (2026-12-14):** fica como está, risco aceito. As opções eram um interceptor que confere o `@PreAuthorize` antes de ler a requisição, a regra por URL ou o `@Validated`.
  - **Para a T5.4:** a matriz vai precisar atribuir a Unidade da matriz ao Operador, que passa a enxergar só as Unidades dele.
  - **Verificação:** 304 testes unitários e 249 de integração verdes (o `AuthorizationMatrixIT` tem 122).

- **2026-12-14, T5.4** (commit 892bb53):
  - **O que entrou:**
    - a `V7__operator_unit.sql` (banco da Empresa): uma tabela de ligação com as duas chaves estrangeiras e um índice no `unit_id`;
    - a entidade `OperatorUnit`, com chave composta;
    - `PUT /users/{id}/units`, que troca o conjunto inteiro (uma lista vazia tira todas) e responde `200 {"unitIds":[...]}`;
    - a lista da equipe ganhou `unitIds`.
  - **O alcance (o BOLA do OWASP):**
    - Um novo `UnitScope` lê as Unidades do Operador no banco da Empresa a cada requisição. Elas não vão no JWT: a mudança vale na próxima requisição, sem novo login e sem encerrar Sessões. O teste prova isso.
    - Os services conferem o alcance no mesmo ponto em que já conferiam se a Unidade existe:
      - a Unidade, a Tabela de preços, a lista de Estadias e o check-in, numa Unidade alheia, dão `404 UNIT_NOT_FOUND`;
      - a Estadia e o checkout, numa Estadia alheia, dão `404 STAY_NOT_FOUND`.
    - O corpo é o mesmo de uma inexistente, menos `instance` e `requestId`, e o teste compara os dois.
    - Gestor, Consultor e Admin não têm restrição, nem consulta a mais.
    - O que roda sem requisição, como a subida da API, também não tem restrição. Todas as rotas HTTP exigem Sessão.
  - **No checkout:** o alcance é conferido logo depois da leitura com trava e antes das regras do domínio. O Operador não descobre nem se a Estadia alheia já foi encerrada.
  - **Decisão nova:** atribuir Unidades a quem não é Operador dá `409 UNITS_ONLY_FOR_OPERATORS`. Uma Unidade inexistente dá `404 UNIT_NOT_FOUND` e nada é gravado. Ids repetidos viram um só.
  - **Decisão nova, o lado restritivo primeiro:** mudar o Perfil ou revogar o Vínculo tira as Unidades, antes de mudar o cadastro e numa transação à parte. Assim nada antigo volta a valer se a pessoa voltar a ser Operador. Se a mudança cair no meio, o pior caso é um Operador sem Unidades.
  - **Risco aceito**, como a D34: duas trocas simultâneas de Unidades para o mesmo Operador podem colidir na chave primária, e uma delas responde `500`.
  - **Pacotes:** `OperatorUnit`, `UnitScope` e `UnitAssignmentService` ficaram em `tenant.unit`, porque respondem "que Unidades esta pessoa alcança". O `TeamService` confere o Perfil. Assim não há ciclo entre `tenant.unit` e `tenant.user`. O `CurrentSession` (em `shared/security`) lê o Perfil do `SecurityContext`.
  - **Testes:**
    - o `OperatorUnitsIT` é novo e tem 5 testes:
      - sem Unidade, as listas vêm vazias, e a Unidade alheia dá o mesmo corpo que a inexistente;
      - o Operador vê e opera só as dele: 404 em Unidade, Tabela, Estadias, check-in, Estadia e checkout alheios, e a Estadia alheia continua aberta;
      - a mudança vale na próxima requisição;
      - as regras da atribuição;
      - a mudança de Perfil tira as Unidades;
    - o `UnitScopeTest` (unitário) é novo e tem 3 testes;
    - a matriz ganhou a rota nova (25 rotas). O Operador da matriz recebe a Unidade dela.
  - **Verificação:**
    - 307 testes unitários e 259 de integração verdes.
    - No `dev`, as duas `V7` rodaram: a do autenticador e a do banco das Empresas, na demo-a e na demo-b.
    - O smoke test usou um Operador de teste novo (`smoke-op-<ts>`), cadastrado pelo Admin na demo-a:
      - Convite aceito, login;
      - sem Unidade: `[]`;
      - a Unidade alheia: `404 UNIT_NOT_FOUND`;
      - depois de atribuir a Unidade 1, ela responde `200`;
      - `/users` para o Operador: `403 ACCESS_DENIED`;
      - o Gestor vê `unitIds`.
    - O log tem só ids, sem e-mail nem token.

- **2026-12-14, T6.1** (commit 5a7b58a):
  - **Referências:** Vlad Mihalcea, *ManyToOne best practices* e *N+1 query problem*; Baeldung, *N+1 in Spring*. A regra: `@ManyToOne` sempre `LAZY`, porque o padrão do JPA é EAGER, e a consulta que precisa da associação a busca junto, com `@EntityGraph` ou `join fetch`.
  - **A migration `V8__stay_by.sql`:**
    - `check_in_by` e `check_out_by` são chaves estrangeiras para `tenant_user`, no mesmo banco. É o ganho da ADR 0013.
    - As duas são nulas, por causa das Estadias antigas.
    - A `CHECK ck_stay_check_out_by` impede gravar quem fez o Checkout sem que tenha havido Checkout.
    - Não há índice nas duas colunas, porque nenhuma consulta busca Estadias pela pessoa. O índice entra quando houver um relatório por Operador.
  - **A entidade:** a `Stay` exige quem fez em toda Estadia nova: no construtor e no `checkOut(now, by)`. Quem fez é o cadastro, no banco da Empresa, de quem está na Sessão (`CurrentSession.userId()`, novo). Se o cadastro não existir, é bug e vira `500`.
  - **Sem N+1:**
    - a lista de Estadias em aberto usa `@EntityGraph("checkInBy")`;
    - o detalhe usa um novo `findWithPeopleById`, com `@EntityGraph` dos dois;
    - no Checkout, a leitura com trava continua sem JOIN, porque o `FOR UPDATE` travaria também a linha do `tenant_user`. O nome de quem fez o Check-in é carregado com `Hibernate.initialize`, dentro da transação, já que o open-in-view está desligado.
  - **A resposta:** a Estadia ganhou `checkInBy` e `checkOutBy`, só com os nomes (o mínimo da RF-12). Estadias antigas vêm com `null`.
  - **Testes:**
    - o `StayAuthorshipIT` é novo e tem 2 testes:
      - o Gestor faz o Check-in e o Operador, o Checkout; os dois nomes aparecem na resposta, na lista e no detalhe, e o nome continua depois da revogação do Operador;
      - uma Estadia antiga vem sem autor, e o banco recusa o autor do Checkout sem Checkout.
    - `StayTest` e `StayServiceTest` foram adaptados. O `StayServiceTest` confere quem fez o Check-in e quem fez o Checkout, que são pessoas diferentes.
  - **Verificação:**
    - 307 testes unitários e 261 de integração verdes.
    - No `dev`, a `V8` rodou na demo-a e na demo-b.
    - Pelo `curl`, como Admin na demo-a:
      - o Check-in mostra `"checkInBy":"Admin da plataforma"`, que já é o aceite da T6.2;
      - a Estadia antiga SMK4T43 vem com `null`;
      - o Checkout e o `GET /stays/{id}` mostram os dois nomes.
    - Com o SQL do Hibernate ligado, a lista é **um SELECT só**: `from stay s1_0 left join tenant_user cib1_0 on cib1_0.id=s1_0.check_in_by`.

- **2026-12-14, T6.2** (commit bec5a70):
  - **O que já vinha das tarefas anteriores:**
    - o cadastro do Admin criado na primeira entrada (T4.1);
    - o Admin marcado na lista (T5.1);
    - as proteções do cadastro dele (T5.2);
    - o nome dele nas Estadias (T6.1).
  - **O que faltava da ADR 0014:** "a Empresa vê **quando** o Admin entrou e o que fez".
  - **Decisão nova, por princípio, a transparência que a ADR 0014 promete:**
    - A `V9__tenant_user_last_login.sql` guarda o último acesso de cada pessoa à Empresa. O login o grava, e o Gestor o vê na lista (`lastLoginAt`), nulo para quem nunca entrou.
    - Vale para todos, não só para o Admin, porque é o mesmo dado e ajuda o Gestor com a equipe.
    - O log do login marca a entrada do Admin com "(Admin da plataforma, ADR 0014)".
  - **Detalhe técnico:** o último acesso é gravado com um `UPDATE` direto (`@Modifying`), e não pelo dirty checking da entidade. Um UPDATE em massa (*bulk update*) não incrementa o `version`. Assim, dois logins simultâneos, ou um login durante a mudança de Perfil, não causam conflito de travamento otimista. Na entidade, a coluna é somente leitura (`insertable = false, updatable = false`).
  - **Bug achado e corrigido (da T5.2):** mudar o Perfil do Admin dava `404`, e não `403`.
    - **A causa:** o Admin não tem Vínculo nas Empresas (entra pelo privilégio), e a checagem "tem Vínculo?" vinha antes de "quem pode?".
    - **A correção:** o `TeamService.changeRole` confere a permissão primeiro.
    - **Por que escapou:** o `TeamChangesIT` só testava a revogação do Admin, que já dava `403`.
  - **Testes:** o `PlatformAdminInTenantIT` é novo e tem 4 testes:
    - o Admin cria Unidade e Tabela e faz o Check-in, e a Estadia mostra "Admin da plataforma";
    - o Gestor vê o Admin marcado e com o último acesso, e cada entrada atualiza o mesmo cadastro;
    - o Gestor não revoga o Admin nem muda o Perfil dele (`403`), e o Admin continua ativo;
    - o Admin só aparece nas Empresas em que entrou, e quem nunca entrou tem `lastLoginAt` nulo.
    
    O relógio da API anda de segundo em segundo (`ClockConfig`), então o teste do "cada entrada atualiza" volta o valor um dia no banco antes da segunda entrada.
  - **Verificação:** 307 testes unitários e 265 de integração verdes. A `V9` roda no `dev` no smoke test do fim da Fase 6.

- **2026-12-14, T6.3:**
  - **Referência:** o OWASP WSTG, *Testing JSON Web Tokens*. Ele cobre a adulteração de claim com a assinatura original e o `alg: none`. O `SessionIT` já tinha o `alg: none`, o HS512 e a troca do `role`. Esta tarefa acrescenta o ataque que importa para o isolamento: trocar a Empresa.
  - **Quatro testes novos no `TenantIsolationIT`:**
    1. **A Sessão da iso-a com `X-Tenant-ID: iso-b`** lê e grava na iso-a: o `/tenant/info`, a lista, e uma Unidade criada que não aparece na iso-b.
    2. **O JWT da iso-a com a claim `tenant` trocada para iso-b** e a assinatura original dá `401`. O teste confere que a claim existia e foi mesmo trocada; sem essa guarda, ele passaria sem provar nada.
    3. **O Gestor da iso-a não alcança os Usuários da iso-b:**
       - reenviar o Convite, mudar o Perfil, trocar as Unidades e revogar dão `404 USER_NOT_FOUND`;
       - a lista da iso-a não mostra o Usuário da iso-b;
       - na iso-b, nada muda.
    4. **O Consultor com as duas Empresas** só enxerga a da Sessão: cada login mostra só a sua Empresa e as suas Unidades.
  - **A mutação do aceite, feita e desfeita à mão:** o `JwtTenantResolver` voltou a ler o header `X-Tenant-ID` primeiro. O teste 1 falhou, e o arquivo foi restaurado (o `git diff` ficou vazio).
  - **Verificação:**
    - 307 testes unitários e 269 de integração verdes (o `TenantIsolationIT` tem 15).
    - No smoke test do fim da Fase 6, no `dev`:
      - a `V9` rodou na demo-a e na demo-b;
      - o Admin aparece marcado na lista da demo-a, com `lastLoginAt`;
      - `GET /tenant/info` com `X-Tenant-ID: demo-b` respondeu `demo-a`;
      - o token com a claim trocada para demo-b, montado no shell, deu `401`.
    - Nenhum JWT nem token no log.
  - **O plano 003 está implementado.** As decisões novas de todas as fases estão neste registro, para a revisão do Gustavo. Os destaques:
    - a marca de Consultor no Vínculo (T5.1), que talvez peça um adendo à ADR 0013;
    - o último acesso (T6.2);
    - o 400 antes do 403 do `@PreAuthorize` (T5.3).

- **2026-12-14, revisão do Gustavo:**
  - As decisões novas do registro estão aprovadas.
  - O 400 antes do 403 do `@PreAuthorize` (T5.3) fica como está, como risco aceito. Quem vê a mensagem de validação já tem Sessão na Empresa, e o que ela revela são só as regras de validação da rota.
