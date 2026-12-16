# Plano 004: O front da apresentação

- **Análise:** [004](../analises/004-front.md)
- **ADRs:** [0017](../decisoes/0017-front-e-api-na-mesma-origem.md) (uma origem só), [0018](../decisoes/0018-front-em-repositorio-separado.md) (repositório separado), [0019](../decisoes/0019-pilha-do-front.md) (a pilha do front), [0020](../decisoes/0020-admin-escolhe-a-empresa-no-login-com-busca.md) (a escolha da Empresa no login, com busca). Continuam valendo [0012](../decisoes/0012-jwt-em-cookie-httponly.md) (cookie `HttpOnly` e CSRF), [0014](../decisoes/0014-admin-com-acesso-a-todas-as-empresas.md) (o Admin nas Empresas), [0015](../decisoes/0015-nao-revelar-se-um-email-existe.md) (a mesma mensagem no "esqueci a senha") e [0016](../decisoes/0016-senhas-argon2id-e-regras.md) (as regras de senha).
- **Status:** em andamento
- **Ordem:** a pedido do Gustavo (2026-12-15), a T2.1 (o design) vem primeiro. As outras tarefas seguem a numeração depois dela.

> **Convenções:**
> - **Repositórios:** cada tarefa diz onde acontece. **[api]** é este repositório. **[web]** é o `myparking-web`, numa pasta ao lado desta (ADR 0018).
> - **Cada tela traz o próprio teste do Playwright**, e o tratamento de erros da RN-07 vem pronto do `api.ts` (T3.2). Nada disso fica para o fim.
> - **O código segue o design** aprovado na T2.1. Se a implementação pedir uma mudança, o design é atualizado junto (D12).
> - **Nenhum token no `localStorage`, nenhum recurso de CDN e nenhum `dangerouslySetInnerHTML`** (análise 004, seção 5).
> - **Versões exatas** em toda dependência do npm (ADR 0019).

## Decisões tomadas no planejamento
Pequenas, seguindo as decisões da análise. Ficam aqui para a revisão do Gustavo.

- **P1: os caminhos que o proxy repassa para a API** (ADR 0017): `/auth`, `/platform`, `/units`, `/stays`, `/users` e `/vehicle-catalog`. As rotas do front usam nomes em português (`/login`, `/empresas`, `/unidades`, `/equipe`, `/estadias`, `/definir-senha`, `/redefinir-senha`, `/esqueci-a-senha`), para nunca colidir com um caminho da API.
- **P2: os scripts ficam em `docs/scripts/`**, ao lado do `login.sh`: `zerar-dev.sh` (D9) e `limpar-e2e.sh` (D11).
- **P3: o Playwright lê as credenciais do Admin das variáveis `ADMIN_EMAIL` e `ADMIN_PASSWORD`**, as mesmas do `.env` da API. Elas nunca entram no repositório do front.
- **P4: a versão do HeroUI é escolhida na T2.1**, a última estável do `@heroui/styles` naquele dia. A T3.1 instala a mesma, exata. **Escolhida em 2026-12-15: 3.2.9** (com o Tailwind 4.3.5, que vem embutido no CSS dela).

## Fase 1: a API pronta para o front [api]
Ao fim desta fase:
- o `/auth/me` diz o nome de quem está logado e o da **Empresa**;
- a lista de **Empresas** tem busca;
- existem os scripts para zerar o `dev` e para limpar os dados dos testes.

- [x] **T1.1: O `/auth/me` com o nome da pessoa e o da Empresa**
  - **O que:**
    - O `SessionResponse` ganha `name` e `tenantName`, na resposta do login e do `GET /auth/me`.
    - **Numa Empresa:** o `name` vem do cadastro na **Empresa** (`TenantUser`). Para o **Admin**, é o "Admin da plataforma" que o `TenantUser.platformAdmin` já grava. O `tenantName` vem do autenticador.
    - **Na "Plataforma":** o `name` é "Admin da plataforma" (o **Usuário** do autenticador não tem nome, A1) e o `tenantName` é nulo.
    - O JWT não muda: os nomes são lidos no banco, como decidido na T4.1 do plano 003.
  - **Arquivos:** `platform/auth/dto/SessionResponse.java`, `platform/auth/AuthController.java`, testes de integração
  - **Conceito:** por que o nome não vai no JWT (um nome trocado ficaria velho até o token vencer); a leitura nos dois bancos numa chamada só.
  - **Aceite:** o Gestor vê o próprio nome e o da **Empresa**; o **Admin** numa **Empresa** vê "Admin da plataforma" e o nome dela; na "Plataforma", vê "Admin da plataforma" sem **Empresa**. (RF-07, D7)
  - **Verificar:** `./mvnw verify`; `docs/scripts/login.sh` seguido de `GET /auth/me`

- [ ] **T1.2: O script para zerar o `dev`**
  - **O que:** `zerar-dev.sh` para a API se ela estiver rodando pelo script, roda `docker compose down -v` e `docker compose up -d` e espera os bancos ficarem prontos. Antes de apagar, pede confirmação: os volumes do `dev` somem.
  - **Arquivos:** `docs/scripts/zerar-dev.sh`
  - **Conceito:** volumes do Docker e o que o `-v` apaga; por que a subida da API recria o Admin, a demo-a, a demo-b e os **Convites** dos Gestores.
  - **Aceite:** depois do script e da subida da API, existem só a demo-a e a demo-b, e os dois **Convites** novos chegam ao Mailpit. (RF-09, D9)
  - **Verificar:** rodar o script, subir a API e conferir `GET /platform/tenants` e o Mailpit (`localhost:8025`)

- [x] **T1.3: O script de limpeza dos testes E2E**
  - **O que:**
    - `limpar-e2e.sh` apaga o que os testes criaram, direto no Postgres do `dev`:
      - no `postgres-tenants`: os bancos `parking_e2e_*` e os logins `parking_e2e_*_user`;
      - no autenticador: as **Empresas** com slug `e2e-*` (com o histórico de status, os **Vínculos** e as **Sessões** delas) e os **Usuários** com e-mail `@e2e.test`.
    - **A trava:** os nomes saem de uma consulta filtrada pela marca, e cada nome é conferido de novo com uma expressão regular antes do `DROP`. O script recusa rodar fora do `dev`: só se conecta ao `localhost`.
    - Mostra quantas **Empresas** e **Usuários** apagou.
  - **Arquivos:** `docs/scripts/limpar-e2e.sh`
  - **Conceito:** por que `DROP DATABASE` não aceita parâmetro (a mesma defesa por lista permitida do `TenantDatabaseNames`); por que encerrar as conexões do banco antes de apagá-lo; os efeitos em cascata das chaves estrangeiras.
  - **Aceite:** com uma **Empresa** `e2e-*` e outra comum criadas no `dev`, o script apaga só a primeira; a demo-a e a demo-b continuam intactas; rodar de novo não dá erro. (D11)
  - **Verificar:** criar uma **Empresa** `e2e-teste` pelo `curl`, rodar o script e conferir `\l` no `postgres-tenants` e `GET /platform/tenants`

- [x] **T1.4: A busca na lista de Empresas**
  - **O que:**
    - `GET /platform/tenants` ganha o parâmetro `q`, junto com o `status` e a paginação que já existem. Ele procura no nome e no slug, sem diferenciar maiúsculas; se o termo tiver dígitos, procura também no CNPJ só pelos dígitos.
    - **Validação:** no máximo 100 caracteres (`400` com o erro do campo). O `%`, o `_` e a barra invertida digitados viram texto literal (*escape* do `LIKE`).
    - **Índice:** uma migração do autenticador cria a extensão `pg_trgm` e um índice GIN trigram no nome e no slug. A `pg_trgm` é uma extensão "confiável" desde o Postgres 13: o dono do banco a cria sem superusuário (a conferir no `docker-compose`).
  - **Arquivos:** `platform/PlatformTenantController.java`, `platform/TenantQueryService.java`, `platform/TenantRepository.java`, `db/migration/autenticador/V8__tenant_search_index.sql`, testes de integração
  - **Conceito:** por que um B-tree não atende `ILIKE '%termo%'` e um índice trigram atende; o `EXPLAIN` mostrando o índice; o escape do `LIKE`; por que a consulta parametrizada evita *SQL injection*.
  - **Aceite:**
    - "demo" acha a demo-a e a demo-b; "DEMO" também.
    - Um pedaço do CNPJ, com ou sem pontuação, acha a **Empresa**.
    - `q=%` não traz todas.
    - A busca combina com o filtro de status e com a paginação.
    - Um `q` de 101 caracteres dá `400`.
    
    (RF-03, D13)
  - **Verificar:** `./mvnw verify`; `curl` com `?q=demo&status=ACTIVE`; `EXPLAIN` da consulta no `psql`, com muitas **Empresas** de teste

## Fase 2: o design [Claude Design]
Ao fim desta fase: o Gustavo vê e aprova todas as telas antes de qualquer código.

- [x] **T2.1: As telas no Claude Design**
  - **O que:**
    - Um design em alta fidelidade com o CSS real do `@heroui/styles`, na versão escolhida (P4), e o Tailwind para o layout.
    - **Telas:** login, escolha da **Empresa**, definir senha, esqueci a senha, **Empresas** (lista, cadastro, **Gestor**, suspender), **Unidades**, **Tabela de preços**, **Equipe** (lista, cadastro, **Perfil**, **Unidades**) e **Estadias** (lista, **Check-in**, **Checkout**).
    - **Estados:** a barra de cima de cada **Perfil**, a lista vazia, o erro com o `requestId`, o `403` do **Operador**, a **Empresa** suspensa no login, as confirmações de revogar e suspender e o botão em andamento.
    - **Os textos de verdade:** os rótulos, as mensagens da API e os nomes do glossário.
  - **Arquivos:** um artefato de design no Claude, privado do Gustavo
  - **Conceito:** o design como fonte da verdade (o papel do Figma); por que usar o mesmo CSS do código em vez de imitá-lo.
  - **Aceite:** o Gustavo aprova cada tela; a versão do HeroUI fica anotada neste plano. (D12)
  - **Verificar:** revisão do Gustavo no artefato, por comentários

## Fase 3: a base do front [web]
Ao fim desta fase: o front sobe no `http://localhost:5173`, fala com a API pela mesma origem, e o Playwright roda um teste vazio com os dados de setup criados e limpos.

- [x] **T3.1: O projeto**
  - **O que:**
    - Vite, React 19 e TypeScript; HeroUI v3 (P4), Tailwind v4 e React Router 8 no modo declarativo (ADR 0019, atualizada na T3.1); axios numa versão fora das maliciosas (1.14.1 e 0.30.4).
    - `save-exact=true` no `.npmrc`, para versões exatas.
    - `vite.config.ts` com o proxy dos caminhos da API (P1) para a 8080.
    - Um layout vazio com as rotas.
    - O README: o que é o projeto, como subir a API, os bancos e o Mailpit do repositório da API, e o link para a análise 004.
  - **Arquivos:** `package.json`, `.npmrc`, `vite.config.ts`, `src/main.tsx`, `src/App.tsx`, `src/index.css`, `README.md`
  - **Conceito:** o que o Vite faz no `dev` e no `build`; o proxy reverso como uma origem só (ADR 0017); faixas de versão (`^`, `~`) e o lockfile.
  - **Aceite:** `npm run build` sem erros de tipo; nenhuma dependência com `^` ou `~`; uma chamada a `/auth/me` pela 5173 chega à API e volta `401`. (D3, D10, A3, A4)
  - **Verificar:** `npm run dev` e, no Chrome, abrir `http://localhost:5173/auth/me`; `npm run build`

- [x] **T3.2: O módulo de chamadas (`api.ts`)**
  - **O que:**
    - Uma instância do axios com a configuração do XSRF escrita à vista (`xsrfCookieName: 'XSRF-TOKEN'`, `xsrfHeaderName: 'X-XSRF-TOKEN'`, só para a mesma origem), com um comentário que liga cada linha à ADR 0012.
    - Um tipo `ApiError` com o `ProblemDetail` (`code`, `detail`, `requestId`, erros de campo).
    - Os *interceptors* da RN-07: `401` numa tela logada leva ao login; `403 TENANT_SUSPENDED` chama o `/auth/logout` e leva ao login com o aviso; outro erro segue para a tela; as telas de entrada tratam os próprios erros.
    - Um componente de erro que mostra a mensagem e o `requestId`.
    - Os tipos das respostas da API usadas no ciclo.
  - **Arquivos:** `src/api/api.ts`, `src/api/types.ts`, `src/components/ErrorMessage.tsx`
  - **Conceito:** *interceptors*; o *double-submit cookie* visto do front; por que decidir pelo `code` e não só pelo status.
  - **Aceite:** um POST sem o cookie `XSRF-TOKEN` não acontece sem o header; o componente mostra o `requestId` que a API devolveu; a senha errada não redireciona. (RF-08, RN-07)
  - **Verificar:** no Chrome, a aba Network mostra o `X-XSRF-TOKEN` num POST; o `requestId` da tela aparece no log da API

- [x] **T3.3: A base do Playwright**
  - **O que:**
    - O `playwright.config.ts` com o Chromium, o `baseURL` em `http://localhost:5173` e o `webServer` que sobe o Vite.
    - O **projeto de setup**, que cria pela API a **Empresa** `e2e-<data e hora>`, o **Gestor** e o **Operador**, com e-mails `@e2e.test`. Os **Usuários** definem a senha pelo link do **Convite**, lido na API do Mailpit, e o setup guarda as **Sessões** para os outros testes.
    - O `npm run e2e` roda os testes e, no fim, o `limpar-e2e.sh` do repositório da API, pela variável `API_DIR`, com o padrão `../api`.
    - As credenciais do **Admin** vêm de `ADMIN_EMAIL` e `ADMIN_PASSWORD` (P3).
  - **Arquivos:** `playwright.config.ts`, `e2e/setup.ts`, `e2e/support/mailpit.ts`, `e2e/smoke.spec.ts`, `package.json`
  - **Conceito:** teste de ponta a ponta; projetos de setup e dependências do Playwright; o *storage state* (a **Sessão** guardada entre os testes).
  - **Aceite:** `npm run e2e` cria os dados, roda um teste que abre a página e, no fim, deixa o `dev` sem nenhuma **Empresa** `e2e-*`. (D8, D11)
  - **Verificar:** `npm run e2e`; depois, `GET /platform/tenants` sem `e2e-*`

## Fase 4: entrar no sistema [web]
Ao fim desta fase: as quatro pessoas da demo entram, veem quem são e saem.

- [x] **T4.1: Login, escolha da Empresa, barra de cima e menu**
  - **O que:**
    - **A tela de login.** Se a API pedir a escolha, a tela lista as opções: "Plataforma" e as **Empresas** ativas para o **Admin**, as **Empresas** do **Consultor**. Um campo de busca filtra a lista no navegador, por nome ou slug, sem diferenciar maiúsculas e acentos (D14, RN-09).
    - **A barra de cima,** com o nome, o **Perfil** e a **Empresa** (T1.1), e o logout.
    - **O menu por Perfil:**
      - o **Admin** na "Plataforma" vê **Empresas**;
      - o **Gestor** e o **Admin** numa **Empresa** veem **Unidades**, **Equipe** e **Estadias**;
      - o **Operador** vê **Estadias**;
      - o **Consultor** vê as telas de leitura.
    - **Na abertura,** o `GET /auth/me` decide entre o login e a tela inicial.
  - **Arquivos:** `src/pages/LoginPage.tsx`, `src/pages/ChooseTenantPage.tsx`, `src/components/TopBar.tsx`, `src/auth/session.tsx`, `e2e/login.spec.ts`
  - **Conceito:** o estado da **Sessão** no front sem guardar token (o cookie é invisível ao JavaScript, e o `/auth/me` é a fonte); por que esconder o menu é só conforto.
  - **Aceite:**
    - O **Admin** escolhe a "Plataforma" ou uma **Empresa**, e a busca acha a demo-b digitando "demo b".
    - O **Gestor** entra direto.
    - O menu muda com o **Perfil**.
    - Trocar de **Empresa** é sair e entrar.
    - O F5 mantém a pessoa logada.
    - A senha errada mostra a mensagem na própria tela.
    
    (RF-01, RF-07, RN-01, RN-02, RN-03, RN-07, RN-09)
  - **Verificar:** `npm run e2e` (`login.spec.ts`)

- [x] **T4.2: As telas de senha**
  - **O que:**
    - `/definir-senha` e `/redefinir-senha` leem o token do fragmento e o tiram da barra com `history.replaceState` antes de qualquer outra coisa.
    - Uma `<meta name="referrer" content="no-referrer">` cuida do `Referer`.
    - As regras da senha (RN-13 da análise 003) são conferidas ao digitar, com as expressões regulares Unicode da RN-09, num `src/auth/passwordRules.ts` com teste próprio. O botão só habilita quando elas passam. A regra das senhas comuns e do e-mail fica na API, e os erros dela aparecem por campo.
    - "Esqueci minha senha" confere o formato do e-mail antes de enviar e sempre mostra a mesma mensagem (ADR 0015).
  - **Arquivos:** `src/pages/SetPasswordPage.tsx`, `src/pages/ForgotPasswordPage.tsx`, `src/auth/passwordRules.ts`, `index.html`, `e2e/password.spec.ts`
  - **Conceito:** o fragmento da URL; `history.replaceState`; o `Referrer-Policy`; por que a mesma mensagem para um e-mail existente e um inexistente.
  - **Aceite:**
    - Depois de abrir o link, a barra não tem o token.
    - Uma senha fraca mostra as regras que faltam, e "Senh@Curta1" não habilita o botão.
    - Uma senha com acento e emoji conta os caracteres como a API (*code points*).
    - O link usado de novo mostra o erro da API.
    - O "esqueci a senha" responde igual para um e-mail inexistente.
    
    (RF-02, RN-05, RN-09)
  - **Verificar:** `npm run e2e` (`password.spec.ts`, com o link lido no Mailpit)

## Fase 5: a visão do Admin [web]
Ao fim desta fase: o **Admin** cadastra uma **Empresa** e o **Gestor** dela, e suspende e reativa **Empresas**.

- [x] **T5.1: Empresas**
  - **O que:**
    - **A lista,** com o nome, o slug e o status, a busca, o filtro de status e a paginação (T1.4). O termo da busca espera o usuário parar de digitar (*debounce*) antes de chamar a API.
    - **O cadastro,** que mostra se a **Empresa** ficou ACTIVE ou FAILED. Os erros de campo aparecem por campo, como um CNPJ inválido ou um slug repetido.
    - **O cadastro do Gestor** de uma **Empresa**.
    - **Suspender e reativar.** Suspender pede o motivo e uma confirmação; reativar pede só a confirmação.
  - **Arquivos:** `src/pages/platform/TenantsPage.tsx`, `src/pages/platform/TenantForm.tsx`, `src/pages/platform/ManagerForm.tsx`, `e2e/platform.spec.ts`
  - **Conceito:** formulários com validação dupla (a tela ajuda e a API decide); o `201` com o desfecho no corpo; o *debounce* da busca e o estado da busca na URL (`?q=`), para o F5 e o voltar do navegador manterem a busca.
  - **Aceite:**
    - O cadastro aparece na lista com o status.
    - O **Gestor** cadastrado recebe o **Convite** no Mailpit.
    - A suspensão sem motivo não sai da tela.
    - A busca acha a **Empresa** `e2e-*` pelo nome e pelo CNPJ.
    
    (RF-03, RN-04, RN-09)
  - **Verificar:** `npm run e2e` (`platform.spec.ts`, com uma **Empresa** `e2e-*`)

## Fase 6: a visão da Empresa [web]
Ao fim desta fase: o roteiro inteiro roda pelas telas, da **Unidade** ao **Checkout**.

- [x] **T6.1: Unidades e Tabela de preços**
  - **O que:**
    - **Unidades:** a lista, com busca no front (RN-09), criar e editar.
    - **Tabela de preços:** a vigente e uma nova versão, com **Tolerância**, primeira hora, **Fração** e **Teto diário**.
    - **Formatação:** os valores em reais com duas casas e as datas no fuso do navegador (`Intl`).
  - **Arquivos:** `src/pages/units/UnitsPage.tsx`, `src/pages/units/PriceTablePage.tsx`, `src/format.ts`, `e2e/units.spec.ts`
  - **Conceito:** o `Intl.NumberFormat` e o `Intl.DateTimeFormat`; por que a API manda UTC e a tela converte.
  - **Aceite:**
    - O **Gestor** cria uma **Unidade** e define a tabela.
    - A nova versão passa a ser a vigente.
    - O **Consultor** vê sem os botões de alterar.
    
    (RF-04, RN-01, RN-06, RN-09)
  - **Verificar:** `npm run e2e` (`units.spec.ts`)

- [x] **T6.2: Equipe**
  - **O que:**
    - **A lista,** com as marcas "Admin da plataforma", "Convite pendente" e "desligado", o último acesso e a busca no front por nome, e-mail ou **Perfil** (RN-09).
    - **Cadastrar** um **Operador** ou um **Consultor**.
    - **Mudar o Perfil.**
    - **Revogar,** com confirmação.
    - **Reenviar o Convite.**
    - **Atribuir Unidades** ao **Operador**.
  - **Arquivos:** `src/pages/team/TeamPage.tsx`, `src/pages/team/MemberForm.tsx`, `src/pages/team/UnitsDialog.tsx`, `e2e/team.spec.ts`
  - **Conceito:** a tela como espelho das regras da API (o `409` de mudar o **Perfil** e o "Unidades só para **Operador**"), sem copiá-las no front.
  - **Aceite:**
    - O **Operador** cadastrado aparece com "Convite pendente" até definir a senha.
    - As **Unidades** atribuídas aparecem na lista.
    - O revogado vira "desligado".
    - Os erros da API aparecem com o `requestId`.
    
    (RF-05, RN-04, RN-09)
  - **Verificar:** `npm run e2e` (`team.spec.ts`)

- [x] **T6.3: Estadias**
  - **O que:**
    - **A Unidade:** a escolha entre as **Unidades** que a **Sessão** alcança.
    - **As Estadias em aberto** da **Unidade** escolhida, com busca no front pela placa ou pelo veículo (RN-09).
    - **O Check-in,** com a placa e com marca e modelo em listas do **Catálogo de veículos**.
    - **O Checkout,** que mostra o valor e quem fez cada etapa.
    - **Durante a chamada,** os botões ficam desabilitados.
  - **Arquivos:** `src/pages/stays/StaysPage.tsx`, `src/pages/stays/CheckInForm.tsx`, `src/pages/stays/CheckoutDialog.tsx`, `e2e/stays.spec.ts`
  - **Conceito:** estado de carregamento e o duplo clique; por que o botão desabilitado não substitui a idempotência na API.
  - **Aceite:**
    - O **Operador** vê só as **Unidades** dele.
    - O **Check-in** aparece na lista com quem o fez.
    - O **Checkout** mostra o valor em reais e quem o fez.
    - A placa repetida na mesma **Unidade** mostra o erro da API.
    
    (RF-06, RN-06, RN-08, RN-09)
  - **Verificar:** `npm run e2e` (`stays.spec.ts`)

## Fase 7: as provas e a apresentação [web e api]
Ao fim desta fase: o roteiro da apresentação está escrito, ensaiado e coberto por testes.

- [x] **T7.1: Os testes das provas** [web]
  - **O que:** testes que mostram as garantias do backend pelas telas:
    - o **Operador** tenta uma ação de **Gestor** e recebe a mensagem do `403` sem sair da **Sessão**;
    - o endereço de uma **Unidade** que não é dele dá `404`;
    - o **Gestor** da **Empresa** `e2e-*` não vê nada da demo-a;
    - o **Admin** suspende a **Empresa**, e a próxima ação do **Gestor** leva ao login com o aviso.
  - **Arquivos:** `e2e/proofs.spec.ts`
  - **Conceito:** testar o isolamento pela borda (o que um usuário consegue fazer), além dos testes internos da API.
  - **Aceite:** os quatro cenários passam e aparecem no relatório do Playwright. (RN-01, RN-02, RN-07, isolamento)
  - **Verificar:** `npm run e2e` (`proofs.spec.ts`)

- [ ] **T7.2: O roteiro da apresentação** [api]
  - **O que:** `docs/apresentacao.md` com:
    - os pré-requisitos: Docker, Chrome ou Edge, as variáveis do `.env` e o `zerar-dev.sh`;
    - os passos do roteiro, com o que mostrar em cada um: o **Convite** no Mailpit, o `requestId` no log, o `403`, o `404` e a suspensão;
    - o plano B pelo `curl` (`login.sh`) e o plano B do navegador (o mkcert, D4).
    
    Depois de escrito, um ensaio completo a partir do `dev` zerado.
  - **Arquivos:** `docs/apresentacao.md`
  - **Conceito:** a demonstração como prova dos objetivos do PDI (multi-tenant, segurança, regras de negócio e observabilidade).
  - **Aceite:** o ensaio vai do `zerar-dev.sh` ao **Checkout** sem passos fora do roteiro; o `npm run e2e` passa no mesmo `dev`. (RF-09)
  - **Verificar:** o ensaio, feito pelo Gustavo

## Fase 8: a Capacidade da Unidade nas telas [web] (2026-12-15)
Ao fim desta fase: o front usa tudo o que o backend do plano 005 oferece (análise 005, seção 9).

**Decisões do Gustavo (2026-12-15):**
- **F8a, onde fica o contador de Vagas:** uma tela nova, **Início** (`/inicio`), a primeira do menu e a tela depois do login para o **Gestor**, o **Operador** e o **Consultor**, com um cartão por **Unidade** ao alcance. Opções que ficaram de fora: o topo da tela de **Estadias** (só a **Unidade** escolhida; o **Gestor** não entra lá) e as duas juntas (o dobro de tela). O Admin na Plataforma continua indo a Empresas.
- **F8b, como mostrar a lotação:** as **Vagas** livres primeiro ("0 livres" em vermelho), com a **Ocupação** e o excedente em texto menor ("43 de 40 ocupadas · 3 acima"). A opção que ficou de fora: "43 / 40" com o selo "Lotada (+3)".

- [x] **T8.1: Cadastro e edição da Unidade com Capacidade e Política**
  - **O que:**
    - os tipos `UnitResponse` (`capacity`, `overCapacityAllowed`), `UnitRequest` e `UnitOccupancyResponse`;
    - no formulário: **Vagas de carro** e **Vagas de moto** (inteiros de 0 a 9.999, obrigatórios, com a mesma mensagem da API) e a **Política de lotação** num interruptor ("Permitir Check-in acima da Capacidade", desligado por padrão);
    - na lista: a coluna "Vagas" com a **Capacidade** configurada ("40 carros · 10 motos");
    - o `409 CAPACITY_BELOW_OCCUPANCY` aparece com a mensagem da API.
  - **Arquivos:** `src/api/types.ts`, `src/pages/units/UnitsPage.tsx`, `e2e/units.spec.ts`, e os testes que criam **Unidades** pela API (`e2e/stays.spec.ts`, `e2e/proofs.spec.ts`)
  - **Conceito:** a validação dupla (a tela ajuda, a API decide) com um campo numérico; por que a tela não confere a **Ocupação** antes de salvar (ela muda a cada **Check-in**; quem sabe é a API, com a trava).
  - **Aceite:** o **Gestor** cria uma **Unidade** com **Capacidade** e **Política** e vê os valores na lista; diminuir abaixo da **Ocupação** mostra o erro da API. (RF-06 e RN-05 da análise 005)
  - **Verificar:** `npm run e2e` (`units.spec.ts`)

- [x] **T8.2: A tela Início, com as Vagas**
  - **O que:** `GET /units/occupancy` num cartão por **Unidade** (nome e endereço), com carros e motos lado a lado: as **Vagas** livres em destaque, "N de M ocupadas" e, acima da **Capacidade**, "· K acima"; o selo "Lotada" quando livres = 0; a **Política** "aceita acima da Capacidade" quando ligada; um botão "Atualizar". A rota `/inicio` entra primeiro no menu dos três **Perfis** da **Empresa** e vira a tela depois do login.
  - **Arquivos:** `src/pages/home/HomePage.tsx` (novo), `src/routes.ts`, `src/App.tsx`, `src/auth/session.tsx`, `e2e/home.spec.ts` (novo), `e2e/login.spec.ts`, `e2e/password.spec.ts`
  - **Conceito:** configuração × estado vivo (D20 da análise 005); por que a tela não calcula `available` (a API manda pronto, sem negativo).
  - **Aceite:** o **Operador** vê só as **Unidades** dele; uma **Unidade** com **Capacidade** 1 e um carro dentro mostra "0 livres" e "Lotada". (RF-08, RN-06 e RN-07 da análise 005)
  - **Verificar:** `npm run e2e` (`home.spec.ts`, `login.spec.ts`)

- [x] **T8.3: A lotação no Check-in**
  - **O que:** o `409 UNIT_FULL` (e o raro `UNIT_BUSY`) aparece no formulário de **Check-in** com a mensagem da API, sem fechar o formulário; com a **Política** "permitir", o **Check-in** passa.
  - **Arquivos:** `src/pages/stays/CheckInForm.tsx` (se precisar), `e2e/stays.spec.ts`
  - **Conceito:** a regra fica na API, e a tela só mostra o `code`; o front nunca bloqueia o botão pela contagem que viu (ela pode estar velha).
  - **Aceite:** com a **Unidade lotada** e a **Política** "recusar", o **Check-in** mostra "A Unidade está lotada para carros: 1 de 1 Vagas ocupadas."; com "permitir", passa. (RF-07, RN-03 da análise 005)
  - **Verificar:** `npm run e2e` (`stays.spec.ts`)

- [x] **T8.4: O design atualizado** [Claude Design]
  - **O que:** a tela Início, os campos novos de Unidades e o erro de lotação no **Check-in**, no artefato de design (D12).
  - **Aceite:** o design mostra o que o código faz.

## Para estudar (apresentação do PDI)
Tópicos que o Gustavo marcou para estudar antes de apresentar.

(vazio)

## Rastreabilidade
| Requisito | Tarefas |
|---|---|
| RF-01 | T4.1 |
| RF-02 | T4.2 |
| RF-03 | T1.4, T5.1 |
| RF-04 | T6.1 |
| RF-05 | T6.2 |
| RF-06 | T6.3 |
| RF-07 | T1.1, T4.1 |
| RF-08 | T3.2 (e toda tela) |
| RF-09 | T1.2, T7.2 |
| RN-01 | T4.1, T6.1, T7.1 |
| RN-02 | T4.1, T7.1 |
| RN-03 | T4.1 |
| RN-04 | T5.1, T6.2 |
| RN-05 | T4.2 |
| RN-06 | T6.1, T6.3 |
| RN-07 | T3.2, T4.1, T7.1 |
| RN-08 | T6.3 |
| RN-09 | T1.4, T4.1, T4.2, T5.1, T6.1, T6.2, T6.3 |
| Isolamento entre tenants | T7.1 |
| D3, D10 (ADRs 0017 e 0019) | T3.1 |
| D8, D11 | T1.3, T3.3 |
| D12 | T2.1 |
| D13 | T1.4, T5.1 |
| D14 (ADR 0020) | T4.1 |
| Análise 005: RF-06, RN-05 (Capacidade e Política) | T8.1 |
| Análise 005: RF-08, RN-06, RN-07 (Vagas no Início) | T8.2 |
| Análise 005: RF-07, RN-03 (Unidade lotada) | T8.3 |

## Registro de implementação
(preenchido por /implementar: data, tarefa, resumo, commit)

- **2026-12-15, T2.1 (aprovada pelo Gustavo no mesmo dia):** o design está no Claude, privado, em [MyParking: telas do front](https://claude.ai/artifact/DGYDZHqQXvpyaVEPBhi8jR).
  - **Conteúdo:** 34 quadros, numa linha por **Perfil**: entrar no sistema (4), **Admin** na Plataforma (4), **Gestor** (9), **Admin** numa **Empresa** (9), **Operador** (3), **Consultor** (4) e o componente da barra de cima. No modo Play, o login leva cada pessoa da demo à linha dela, e a navegação não sai dela.
  - **Interações:** os formulários conferem os campos com as regras e as mensagens da API (`UnitRequest`, `PriceRatesRequest`, `LicensePlate`, `PasswordPolicy`), e a **Equipe** segue o `TeamService` (só o **Admin** mexe num **Gestor**; o `409` do **Consultor** com mais de um **Vínculo**). Conferido por um script que roda o JavaScript de cada quadro e simula os cliques principais.
  - **Revisão do Gustavo (2026-12-15):** busca nas listas, fundo na tela toda, conteúdo centralizado em 1120 px, diálogos sobre a tela de origem, a senha conferida ao digitar a busca na escolha da **Empresa** do login, a linha da visão do **Consultor** e a **Tabela de preços** funcionando de ponta a ponta (D13, D14, RN-09; análise 004, "Revisão do design").
  - **Fidelidade:** o CSS é o `heroui.min.css` do `@heroui/styles@3.2.9`, enviado ao canvas, porque ele não pode buscar CDN. O layout em volta dos componentes usa estilo inline; no código, ele vira classes do Tailwind.
  - **Estados:** ficam nos Tweaks de cada quadro. Erros com o `requestId`, lista vazia, **Consultor** sem botões, `403` do **Operador**, **Unidade** alheia (`404`), **Empresa** suspensa no login, botões em andamento.
  - **Navegação:** os botões levam de um quadro a outro no modo Play.
  - **Textos:** as mensagens de erro são as da API, conferidas no código (`ApiException`, `PasswordPolicy`, `PasswordController`). O valor do **Checkout** de exemplo (R$ 39,00 por 3 h 05 min de carro) segue o `PriceRates.priceFor`.
  - **Decisão pequena:** o menu do **Consultor** traz **Unidades** e **Estadias**, sem **Equipe**, porque a matriz de permissões só libera `GET /users` para o **Gestor** e o **Admin**. A análise dizia "as telas de leitura", sem detalhar.
- **2026-12-15, T1.1:** o `SessionResponse` ganhou `name` e `tenantName`, no login e no `GET /auth/me`.
  - O login já tinha os dois em mãos (o cadastro lido no `openTenant` e a `TenantOptionView`) e os passa no `LoginResult`.
  - O `/auth/me` lê os nomes no banco a cada chamada, pela classe nova `SessionNames`: o da **Empresa** no autenticador e o da pessoa no banco da **Empresa** (`TenantContext.callAs`, com o slug do JWT já conferido).
  - **Decidido no caminho (pelo princípio de não derrubar o que não depende do banco da Empresa):** se o banco da **Empresa** estiver indisponível nesta instância, o `/auth/me` responde sem o `name` (com um `WARN`), e o front mostra o e-mail. Antes desta tarefa, o `/auth/me` não dependia do banco da **Empresa**.
  - Verificado: `./mvnw verify` com `SessionIT`, `TenantLoginIT` e `PlatformSessionIT` (25 testes, com as asserções novas dos nomes) e `login.sh` no `dev` (o Admin na "Plataforma" e na demo-a). Sem commit.
- **2026-12-15, T1.2 (escrita; falta o Gustavo rodar):** `docs/scripts/zerar-dev.sh`.
  - **Diferença do plano:** em vez de parar a API, o script **recusa rodar** com ela no ar (testa o `/auth/me`). Nenhum script do projeto sobe a API, então não há um PID guardado para parar; matar o processo pela porta poderia derrubar outro programa. Parar a API é um Ctrl+C.
  - Pede que se digite `ZERAR` (ou `--sim`), roda `docker compose down -v` e `docker compose up -d --wait`.
  - Conferida só a sintaxe (`bash -n`): rodar o script apaga os volumes do `dev`, e isso fica para o Gustavo.
- **2026-12-15, T1.3:** `docs/scripts/limpar-e2e.sh`.
  - Fala com o Postgres por `docker exec` nos containers do `docker-compose.yml`, com o superusuário e pelo socket local. Recusa um `DOCKER_HOST` remoto e containers parados.
  - O autenticador é limpo numa transação, com os filhos antes dos pais (as chaves não têm `ON DELETE CASCADE`). Os tíquetes de login e os links de senha dos **Usuários** `@e2e.test` também saem, senão as chaves impediriam apagar o **Usuário**.
  - Os bancos e os logins vêm do catálogo do servidor (`pg_database`, `pg_roles`), não do cadastro, para pegar também os órfãos. Cada nome é conferido por regex antes do `DROP` e entra como identificador entre aspas (`:"name"` do `psql`).
  - O `DROP DATABASE ... WITH (FORCE)` (PostgreSQL 13+) encerra as conexões do pool da API.
  - Verificado no `dev`, com a API no ar: criei a **Empresa** `e2e-teste` com um **Gestor** `gestora@e2e.test`, suspendi, reativei e abri uma **Sessão** do **Admin** nela. O script apagou 1 **Empresa**, 1 **Usuário**, 1 banco e 1 login. A demo-a e a demo-b ficaram intactas (`GET /units` na demo-a: 200), e a segunda execução apagou 0, sem erro.
- **2026-12-15, T1.4:** `GET /platform/tenants?q=`.
  - **Como:** os filtros opcionais viraram `Specification` (`TenantSpecifications`), e o `TenantRepository` ganhou o `JpaSpecificationExecutor`. O `findByStatus` saiu, porque o status passou a ser um dos filtros. O `q` vai como parâmetro do `like` (*SQL injection*), com o `%`, o `_` e a barra invertida escapados.
  - **Validação:** um `@Size(max = 100)` no `@RequestParam`. O `GlobalExceptionHandler` ganhou o tratamento do `HandlerMethodValidationException`, no mesmo formato `VALIDATION_ERROR` com o campo. O log mostra só `campos=[q]`, nunca o valor.
  - **Decidido no caminho (pelos princípios já combinados):**
    - O CNPJ é buscado **sem a pontuação**, e não "só pelos dígitos": o projeto aceita o CNPJ alfanumérico (`CnpjValidator`), e "12.ABC.345" precisa achar "12ABC345...". Ele só entra na busca se o termo tiver um número.
    - Há um índice trigram também no CNPJ. Sem ele, o `OR` com um campo sem índice faria o banco ler a tabela inteira, e os outros dois índices não serviriam.
  - **A extensão:** a `pg_trgm` foi criada pela migração V8 com o `parking_auth_app`, dono do banco, sem superusuário (extensão *trusted* desde o PostgreSQL 13), no `dev` e nos testes.
  - **Verificado:**
    - `./mvnw verify` completo: 307 testes de unidade e 277 de integração, com o `TenantSearchIT` novo (8 cenários, inclusive o `EXPLAIN` com os três índices).
    - No `dev`, pelo `curl`: `?q=demo&status=ACTIVE` traz a demo-a e a demo-b; `?q=DEMO B` traz a demo-b; `?q=%` traz 0; 101 caracteres dão `400`.
    - `EXPLAIN ANALYZE` com 100.000 **Empresas** inseridas numa transação desfeita: `BitmapOr` dos três índices, em cerca de 5 ms, contra 83 ms lendo a tabela inteira. Com 5.000, o planner ainda prefere ler a tabela, que é pequena.
    - Sem commit.
- **2026-12-15, T3.1:** o projeto `myparking-web`, ao lado deste repositório, com `git init` e sem commit.
  - **Decisão do Gustavo:** o React Router 8 (8.5.4), a versão principal atual, em vez do 7 da análise. Ele exige o Node 22.22; o Gustavo atualizou o Node para o 22.24.0, na mesma linha 22. O TypeScript 7.0.2 entrou pela regra da última versão estável (ADR 0019, atualizada).
  - **Versões:** React 19.3.1, Vite 8.4.4, HeroUI 3.2.9, Tailwind 4.3.5, axios 1.22.0. As dependências que o HeroUI pede e não instala (`react-aria`, `react-aria-components`, `@internationalized/date`) estão declaradas, para também terem versão exata.
  - **Pequenas, decididas no caminho:** `engine-strict` no `.npmrc` (o install falha num Node mais velho, em vez de só avisar); `strictPort` no Vite (os links dos e-mails da API apontam para a 5173); o `tsconfig` declara `types: ["vite/client"]`, porque o TypeScript 7 não inclui mais os `@types` sozinho.
  - **Instalação:** `npm install --ignore-scripts`; o único pacote com script de instalação é o `fsevents`, que só existe no macOS.
  - Verificado: `npm run build` sem erros (o `tsc` 7.0.2 e o `vite build`); nenhum `^` ou `~` no `package.json`; `GET http://localhost:5173/auth/me` passou pelo proxy e voltou o `401 UNAUTHENTICATED` da API, com o `requestId` e o cookie `XSRF-TOKEN`; `/empresas` devolve o `index.html` do front.
- **2026-12-15, T3.2:** `src/api/api.ts`, `src/api/types.ts`, `src/components/ErrorMessage.tsx` e `src/routes.ts`.
  - **O CSRF à vista:** `xsrfCookieName`, `xsrfHeaderName` e `withXSRFToken: undefined` (só a mesma origem), cada um com o comentário que o liga à ADR 0012 e ao CVE-2023-45857.
  - **A RN-07 nos *interceptors*:** o `401` numa tela logada e o `403 TENANT_SUSPENDED` saem para o login com `window.location.replace`, e não pelo React Router: a página recarrega, e nenhum dado da **Sessão** que acabou fica na memória. O logout da suspensão usa uma instância sem os *interceptors*, para um `401` ali não disparar outro logout. Nas telas de entrada (`ENTRY_ROUTES`), todo erro fica na tela.
  - **O aviso da suspensão** vai para o login como `?aviso=empresa-suspensa`: a URL leva só a chave, e o texto fica no código, para ninguém montar um link que escreva o que quiser no login.
  - **Achado no caminho:** com uma opção só, o `POST /auth/login` já abre a **Sessão** e devolve o `SessionResponse`. Os tipos ganharam o `LoginResponse` e o `isTenantChoice`, pelo campo `ticket`, como diz o `AuthController`.
  - **Achado no caminho:** a API grava um `XSRF-TOKEN` novo a cada resposta autenticada, inclusive num `GET /units`. O CSRF continua funcionando, porque o axios lê o cookie a cada requisição. A causa por baixo, no Spring Security, não foi investigada.
  - Verificado pelo Playwright (`e2e/api.spec.ts`): o `PUT /auth/password` pelo `api.ts` leva o `X-XSRF-TOKEN` igual ao cookie e chega à regra da senha (`WRONG_CURRENT_PASSWORD`); um `fetch` sem o header leva `403 ACCESS_DENIED`; um `401` numa tela logada leva ao login; a senha errada no login fica na tela (`INVALID_CREDENTIALS`). **Falta:** o `ErrorMessage` mostrando o `requestId` numa tela, que fica para o teste do login na T4.1. (Coberto na T4.1 pelo `login.spec.ts`.)
- **2026-12-15, T3.3:** `playwright.config.ts`, `e2e/setup.ts`, `e2e/cleanup.ts`, `e2e/support/` (`api.ts`, `data.ts`, `env.ts`, `mailpit.ts`) e `e2e/smoke.spec.ts`. O Playwright é o 1.66.0, com o Chromium dele.
  - **O setup** cria a **Empresa** `e2e-<data>-<hora>-<sufixo>` com um CNPJ aleatório válido, espera o banco dela ficar `ACTIVE` e cadastra o **Gestor** (pelo **Admin**) e o **Operador** (pelo **Gestor**). Cada um define uma senha aleatória pelo token do **Convite**, lido na API do Mailpit, e as três **Sessões** ficam em `playwright/.auth`, fora do git.
  - **O cleanup** é o *teardown* do setup, um projeto do Playwright: roda no fim, mesmo com falha, e chama o `limpar-e2e.sh`. No Windows, ele usa o Bash do Git, porque o `bash` do `System32` é o do WSL.
  - **Pequenas, decididas no caminho:** sem `ADMIN_EMAIL` e `ADMIN_PASSWORD`, os testes leem as duas chaves do `.env` da API, como o `login.sh` (P3); `workers: 1`, porque os testes dividem a **Empresa** da rodada; os erros do cliente mostram o status, o `code`, os nomes dos campos e o `requestId`, nunca os valores enviados.
  - **Cuidado conhecido:** enquanto nenhuma tela importa o `api.ts`, o Vite só descobre o axios no meio do primeiro teste e recarrega a página (`optimized dependencies changed`). Some na T4.1, quando o login usar o `api.ts`.
  - Verificado: `npm run e2e` com 6 testes passando (setup, os 3 da T3.2, o smoke e o cleanup); depois, 0 **Empresas** `e2e-*` e 0 bancos `parking_e2e_*`, e as 2 **Empresas** de demonstração intactas.
- **2026-12-15, T4.1:** `src/auth/session.tsx`, `src/pages/LoginPage.tsx`, `src/pages/ChooseTenantPage.tsx`, `src/components/TopBar.tsx`, `src/components/Logo.tsx`, `src/utils/text.ts`, `src/App.tsx` e `e2e/login.spec.ts`.
  - **A Sessão no front** vem só do `GET /auth/me`, na abertura: `undefined` enquanto carrega, `null` sem **Sessão**, ou os dados dela. Nenhum token fica no JavaScript. As telas logadas mostram o *spinner*, depois o login ou a tela. O menu por **Perfil** é só conforto: quem decide é a API (`403`).
  - **A escolha da Empresa:** "Plataforma" primeiro, para o **Admin**; a busca só aparece para ele e filtra no navegador por nome ou slug, sem maiúsculas e acentos (`normalize` com NFD).
  - **Pequena, decidida no caminho [api]:** o `SessionResponse` ganhou o `platformAdmin`. Quando o **Admin** entra numa **Empresa**, o `role` dele é `MANAGER`, e nada na resposta dizia que ele é o **Admin**: a barra mostraria "Gestor". O valor vem do Usuário no banco, como o nome na T1.1, e o JWT não muda. O `TenantLoginIT` confere `false` para a Gestora e `true` para o **Admin** numa **Empresa** e na Plataforma.
  - **Achado no caminho:** o `Alert` do HeroUI não tem `role="alert"`; o `ErrorMessage` e o aviso da suspensão o declaram, para o leitor de tela anunciar o erro.
  - **Ficou de fora do e2e:** o menu do **Consultor**, porque o setup não cria um. Ele entra no e2e quando a Fase 6 cadastrar o **Consultor**.
  - Verificado: `TenantLoginIT` e `SessionIT` (19 testes) e `npm run e2e` com 12 testes passando. O **Gestor** entra direto e continua logado no F5; o **Operador** vê só **Estadias**; o **Admin** acha a demo-b com "demo b", entra na **Empresa** da rodada com o chip "Admin", sai e entra na Plataforma; depois do logout, as telas logadas levam ao login; a senha errada mostra a mensagem e o `Código:` com o `requestId`; o aviso da suspensão aparece. O `./mvnw verify` completo não rodou de novo: o `SessionResponse` só é construído no `AuthController`, que os dois ITs cobrem, e a compilação de todos os testes passou.
- **2026-12-15, T4.2:** `src/auth/linkToken.ts`, `src/auth/passwordRules.ts` (com o `passwordRules.test.ts`), `src/pages/SetPasswordPage.tsx`, `src/pages/ForgotPasswordPage.tsx`, `index.html` e `e2e/password.spec.ts`.
  - **O token sai da barra antes do React:** o `captureLinkToken` roda no `main.tsx`, antes do `createRoot`, guarda o token só na memória e o tira da barra com o `history.replaceState`. Num componente, o `StrictMode` roda a inicialização duas vezes no `dev`, e a segunda já não acharia o token. Um F5 depois disso mostra "Abra de novo o link do e-mail".
  - **As regras iguais às do Java:** a maiúscula usa `\p{Uppercase}`, e não o `\p{Lu}` do design, porque o `Character.isUpperCase` também aceita o `Other_Uppercase`. O especial trata como especiais os três espaços "sem quebra" (U+00A0, U+2007 e U+202F), como o `Character.isWhitespace`. O tamanho conta *code points* depois do NFC.
  - **Pequenas, decididas no caminho:** o teste de unidade roda no `node:test` do próprio Node (`npm test`), sem biblioteca nova; o Node 22.18 em diante já remove os tipos do TypeScript sozinho. Depois de definir a senha, o login mostra "Senha definida" (`?aviso=senha-definida`, a mesma chave fixa da suspensão). O texto do Convite não diz o nome da **Empresa**, porque o front não tem como saber antes de usar o token.
  - Verificado: `npm test` (10 casos, com o emoji, o acento combinado, o dígito árabe-índico e o espaço sem quebra); `npm run build`; `npm run e2e` com 14 testes passando. O link do Convite, lido no Mailpit, abre a tela sem o token na barra; "Senh@Curta1" deixa o botão desabilitado; o e-mail como senha passa no front, e o erro da API aparece no campo; uma senha de 64 *code points* com emoji (65 unidades UTF-16) é aceita, e a pessoa entra com ela; o link usado de novo mostra o erro com o `Código:`; o "esqueci a senha" responde a mesma frase para um e-mail inexistente e para um existente, e o link da redefinição abre a tela "Crie uma senha nova".
- **2026-12-15, T5.1:** `src/pages/platform/TenantsPage.tsx`, `TenantForm.tsx`, `ManagerForm.tsx` e `TenantStatusDialog.tsx`; `src/components/FormDialog.tsx` e `Field.tsx`, que as telas da Fase 6 reutilizam; `src/utils/format.ts`; `e2e/platform.spec.ts`.
  - **A busca na URL:** `?q=`, `?status=ativas|suspensas|falhou` e `?pagina=`, com `replace`, para não encher o histórico a cada tecla. O campo espera 300 ms parado (*debounce*) antes de mudar a URL, e a URL dispara a chamada. Uma resposta que chega depois de outra busca já ter começado é descartada.
  - **O `201` com o desfecho no corpo:** o cadastro olha o `status` da resposta. Com ACTIVE, o modal fecha; com FAILED, o modal avisa, e a lista mostra "Falhou" com o "Reprocessar".
  - **A validação dupla:** a tela confere o slug com a mesma regex da API e tira a pontuação do CNPJ antes de mandar (a API não conserta a entrada). A API decide, e os erros `400` aparecem no campo pelo `errors[].field`.
  - **Pequenas, decididas no caminho:** o "Reprocessar" das Empresas FAILED entrou, porque está no design. Reativar pede a confirmação, como diz esta tarefa, embora o design reative direto.
  - **Diferença do design:** o slug ou o CNPJ repetido (`409 TENANT_ALREADY_EXISTS`) aparece no topo do modal, com o código, e não no campo. A API não diz qual campo repetiu, só a frase. Resolvido depois da T7.2 (veja o registro "409 com o campo").
  - **Achado:** o `vite build` avisa que o *bundle* passou de 500 kB (467 kB antes, com o HeroUI inteiro). Para a demo, não muda nada; dividir por rota (*code splitting*) é o caminho se um dia importar.
  - Verificado: `npm run e2e` com 15 testes passando. O Admin cadastra a Empresa `e2e-<rodada>-p` com o CNPJ pontuado e a vê ativa; o slug repetido mostra o erro com o `Código:`; a busca acha pelo nome e pelo CNPJ pontuado (a resposta da API traz só ela), e o F5 mantém a busca; o Gestor cadastrado recebe o Convite no Mailpit; suspender sem motivo não sai do diálogo, com motivo a Empresa fica "Suspensa"; reativar volta para "Ativa"; o filtro "Suspensas" vai para a URL. O cleanup apagou as 2 Empresas e os 4 Usuários da rodada.
- **2026-12-15, T6.1:** `src/pages/units/UnitsPage.tsx` e `PriceTablePage.tsx` (rota `/unidades/:id/tabela-de-precos`); `formatMoney`, `formatDateTime`, `moneyInput` e `parseMoney` em `src/utils/format.ts` (e não num `src/format.ts`, como o plano dizia: fica junto do `text.ts`); `canManage` no `session.tsx`; `e2e/units.spec.ts`.
  - **O dinheiro:** o campo aceita "12", "12,5" ou "12,50" (até 4 dígitos e 2 casas, o `@Digits(4, 2)` da API). A tela manda um número no JSON, e a API o lê direto num `BigDecimal`. A tabela mostra com o `Intl.NumberFormat` em BRL ("R$ 12,00"), e o "vigente desde" com o `Intl.DateTimeFormat`, no fuso do navegador.
  - **Os erros da API no campo certo:** os nomes vêm com o caminho (`car.dailyCap`), e a regra entre dois campos volta como `car.dailyCapAtLeastFirstHour`, que a tela mostra no Teto diário.
  - **Pequenas, decididas no caminho:** sem tabela, o Gestor já começa pelo formulário da "Primeira versão" (o `404 PRICE_TABLE_NOT_FOUND` vira o aviso do design). O setup do e2e ganhou a Consultora (`consultora-<rodada>@e2e.test`), cadastrada pelo Gestor, para os testes de leitura. As datas da T5.1 passaram ao fuso do navegador, como esta tarefa pede.
  - Verificado: `npm run e2e` com 17 testes passando. O Gestor cria a Unidade (a UF "pr" volta "PR"), a busca acha "Ação" digitando "ACAO", a edição troca o endereço; sem tabela, a tela avisa; o teto menor que a primeira hora e as três casas não saem da tela; a primeira versão mostra "R$ 12,00" e "R$ 3,50 a cada 15 min"; uma nova versão com "R$ 14,00" passa a ser a vigente, também depois do F5. A Consultora vê o menu [Unidades, Estadias], a Unidade e a tabela com "R$ 14,00", sem "Nova Unidade", "Editar" ou "Definir nova versão". O menu do Consultor, que tinha ficado de fora do e2e na T4.1, agora está coberto.
- **2026-12-15, T6.2:** `src/pages/team/TeamPage.tsx`, `MemberForm.tsx` e `UnitsDialog.tsx`; `e2e/team.spec.ts`.
  - **A tela como espelho da API:** a lista mostra as marcas que a API manda (`platformAdmin`, `invitationPending`, `active`), as Unidades do Operador pelo nome e o último acesso no fuso do navegador. Um erro de linha (mudar o Perfil, reenviar) aparece na própria linha, com a mensagem e o código; o `409` de mudar o Perfil é da API, e a tela só o mostra.
  - **Os botões que somem:** só onde o design manda e a API sempre recusaria: o Admin da plataforma, os desligados e, para o Gestor, os outros Gestores (o `checkMayManage` do `TeamService`). O Admin numa Empresa vê "Gestor" entre as opções do Perfil.
  - **Achado no caminho [e2e]:** dentro de um teste, o `playwright.request.newContext()` herda o `storageState` do `test.use`. O cliente de apoio fazia o login com o cookie do Gestor, e a API encerrava a Sessão do navegador (RN-06 da análise 003: o login novo no mesmo navegador substitui o anterior). A API estava certa; o `ApiClient.open` agora começa sem cookies.
  - Verificado: `npm run e2e` com 18 testes passando. O Gestor cadastra um Operador, que aparece com "Convite pendente"; reenviar gera um link novo no Mailpit; um e-mail que já está na Equipe mostra o erro com o `Código:`; a Unidade atribuída aparece na lista; a busca "CONSULTOR" acha pelo Perfil; mudar para Consultor tira as Unidades; depois de definir a senha, o "Convite pendente" some; revogar pede a confirmação, e a pessoa vira "Desligado", sem ações. A linha da própria Gestora não tem ações.
- **2026-12-15, T6.3:** `src/pages/stays/StaysPage.tsx`, `CheckInForm.tsx` e `CheckoutDialog.tsx`; `formatMoment` ("Hoje, 08:12") e `formatDuration` ("3 h 05 min") no `format.ts`; `e2e/stays.spec.ts`. Com ela, saiu o último `Placeholder`.
  - **A Unidade:** vem do `GET /units`, que para o Operador já traz só as atribuídas a ele. A escolhida fica na URL (`?unidade=`).
  - **O Check-in:** a placa é conferida com a mesma regex da API e vai como foi digitada (a API normaliza). A marca e o modelo vêm do Catálogo, e o tipo aparece pelo modelo. O `409 STAY_ALREADY_OPEN` aparece no campo da placa, com o código, como no design: esse código só pode ser da placa.
  - **O duplo clique:** o botão fica desabilitado enquanto a chamada anda, e o modal não fecha. Isso é conforto; a garantia é da API (o índice único das Estadias em aberto no Check-in e a trava com o `409 STAY_ALREADY_CLOSED` no Checkout).
  - **Diferença do design:** o Checkout concluído diz "Calculado pela API com a Tabela de preços da entrada", e não "Tabela vigente desde ...": o `StayResponse` traz só o id da versão, e não a data dela.
  - Verificado: `npm run e2e` com 19 testes passando. Com duas Unidades e só uma atribuída ao Operador, a lista de Unidades dele tem só a dele; o Check-in de "bra-2e19" aparece como BRA2E19, com o veículo, "Hoje," e o nome do Operador; a mesma placa de novo mostra o erro com o código; o Checkout mostra "R$ 0,00" (dentro da Tolerância) e "por Operador E2E", e a Estadia sai da lista.
- **2026-12-15, T7.1:** `e2e/proofs.spec.ts`, com dois ajustes nas telas que as provas pediram.
  - **As provas, pela borda:**
    - o Operador digita `/equipe`: o `403 ACCESS_DENIED` aparece com o código, ele continua logado e volta ao início pelo botão;
    - o Operador abre `/estadias?unidade=<uma Unidade que não é dele>`: o `404 UNIT_NOT_FOUND` aparece com o código, sem o Check-in;
    - o Gestor da Empresa `e2e-*` não vê as Unidades da demo-a (lidas pelo Admin numa Sessão na demo-a), e um `fetch('/units')` com `X-Tenant-ID: demo-a` devolve a mesma lista que sem o header;
    - o Admin suspende a Empresa da rodada, e o próximo clique do Gestor leva a `/login?aviso=empresa-suspensa`, com a Sessão encerrada. O teste reativa a Empresa no `finally`, e o Gestor entra pela tela numa Sessão só dele, porque o front encerra a Sessão na suspensão.
  - **Ajustes nas telas:** a Estadias pede à API a Unidade da URL mesmo fora da lista, e mostra o `404`, em vez de trocar calada para a primeira; a Equipe, com `403`, mostra só o aviso e o "Voltar para o início", como no design.
  - **Corrida achada no caminho [e2e]:** o teste do link usado de novo limpava os cookies com a tela de Estadias ainda carregando (que agora busca o Catálogo). A chamada voltava 401 e o front ia para o login no meio do `goto`. O teste agora sai pelo botão "Sair".
  - **Efeito no `dev`:** a prova do isolamento faz o Admin entrar na demo-a pela API, o que atualiza o "último acesso" dele na Equipe da demo-a (a marca da T6.2 do plano 003). Nada é alterado nos dados da demo-a.
  - Verificado: `npm run e2e` com 23 testes passando, duas vezes seguidas.
- **2026-12-15, T7.2 (rascunho, aberta):** `docs/apresentacao.md`, com os pré-requisitos, o preparo do `dev` e um roteiro de nove passos, cada um com o que fazer, o que mostrar e o objetivo do PDI que ele prova. Fecham com a observabilidade pelo `Código:` procurado no log e com a suspensão. Tem também o plano B pelo `curl` e pelo mkcert.
  - **Achado ao escrever:** uma janela de navegador guarda uma Sessão só (RN-06 da análise 003: o login novo encerra a anterior). Por isso o roteiro pede janelas com cookies separados (a normal e a anônima) para o Admin e o Gestor ficarem logados ao mesmo tempo.
  - **Falta:** o ensaio completo do Gustavo, do `zerar-dev.sh` ao Checkout, que é o aceite da tarefa.
- **2026-12-15, 409 com o campo (decisão do Gustavo, opção B):** o `409 TENANT_ALREADY_EXISTS` passa a trazer `errors: [{field: "slug" | "cnpj", message}]`, o mesmo formato dos 400 (o RFC 9457 permite campos extras no `ProblemDetail`).
  - **Na API:** cada constraint (`uk_tenant_slug`, `uk_tenant_cnpj`) diz o seu campo, nas duas camadas: a checagem prévia e a corrida barrada pelo banco. Só o nome do campo vai na resposta e no log, e nunca o valor digitado. Teste novo: `TenantDuplicateIT`, com 2 testes passando.
  - **No front:** o `TenantForm` mostra o erro embaixo do Slug ou do CNPJ, com o código, como no design. O `platform.spec.ts` confere o campo marcado como inválido e o topo do modal sem alerta.
  - Verificado: `npm run e2e` com 23 testes passando, com a API do `dev` reiniciada no código novo.
  - **Achado no caminho [api, dev]:** cada e-mail passou a levar 18 s, e três testes do Mailpit estouraram o tempo. A causa estava na rede: o DNS reverso da máquina ficou lento, e o `InetAddress.getCanonicalHostName()` levou 9 s numa medição. O Jakarta Mail faz essa consulta duas vezes por e-mail: no EHLO e no `Message-ID` (pelo `InternetAddress.getLocalAddress`). Correção só no `application-dev.yaml`: `mail.smtp.localhost: localhost` e `mail.from` com o remetente. Cada envio caiu para uns 210 ms. Em produção, a configuração fica como está, porque o nome do EHLO conta para o servidor de e-mail aceitar a mensagem.
- **2026-12-15, Fase 8 (T8.1 a T8.4; Gustavo escolheu F8a e F8b no mesmo dia):** o front usa tudo o que o plano 005 da API oferece.
  - **T8.1:** o formulário da Unidade tem "Vagas de carro", "Vagas de moto" e o interruptor "Permitir Check-in acima da Capacidade". A tela confere o inteiro de 0 a 9.999 com as mensagens da API e manda `capacity: {car, motorcycle}`. Os erros de campo voltam como `capacity.car` e `capacity.motorcycle`, e o `Field` os acha pelo `name`. A lista ganhou a coluna "Vagas". A tela não confere a Ocupação: o `409 CAPACITY_BELOW_OCCUPANCY` vem da API e aparece no formulário, que fica aberto.
  - **T8.2:** `src/pages/home/HomePage.tsx`, em `/inicio`. É a primeira do menu e a tela depois do login para o Gestor, o Operador e o Consultor (`homeOf` agora é sempre o primeiro do menu). Cada Unidade é um cartão (`role="region"`) com Carros e Motos lado a lado. "Não recebe motos" aparece quando a Capacidade é 0 e não há ninguém dentro, para não mostrar um "0 livres" vermelho falso.
  - **T8.3:** o `CheckInForm` não mudou. Ele já mostrava o `detail` e o `Código:` de qualquer erro sem campo, e não fechava. O teste novo prova o `UNIT_FULL` e a Política "permitir".
  - **T8.4:** o design ganhou o quadro Início (com Tweaks de Perfil e da lista vazia) e o Início de cada Perfil. A barra de cima passou a ter o Início no menu, e o login e a escolha da Empresa levam a ele. Nas Unidades entraram os campos, o interruptor, a coluna e o Tweak "capacidade abaixo da Ocupação"; no Check-in, o Tweak "Unidade lotada".
  - **Testes:** `e2e/home.spec.ts` (novo): o Início lotado, o 409 da Capacidade, o `UNIT_FULL` e o excedente com "permitir", e o Operador sem a Unidade que não é dele. Também foram atualizados o `units.spec.ts` (Vagas e validação), as Unidades criadas pela API (com `capacity`) e as URLs depois do login (`/inicio`).
  - **Achados nos testes:**
    - `getByLabel('Cidade')` também achava o interruptor, porque "Capa**cidade**" contém "cidade"; o teste agora usa o `textbox` pelo nome.
    - `getByRole('dialog')` achava duas coisas: o modal e a lista de Modelo, que ainda estava fechando. O teste agora procura o dialog pelo nome "Check-in".
  - Verificado: `npm run typecheck`, `npm test` (10), `npm run build` e `npm run e2e` com 25 testes passando, duas vezes seguidas, na API do `dev` com o código do plano 005.
