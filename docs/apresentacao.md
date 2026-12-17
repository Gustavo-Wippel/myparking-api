# Roteiro da apresentação do PDI

O roteiro mostra, pelas telas do `myparking-web`, os quatro objetivos do PDI: a arquitetura multi-tenant, a segurança, as regras de negócio e a observabilidade. Cada passo diz o que fazer, o que mostrar e qual objetivo ele prova.

Plano 004, T7.2; o passo 8 é do plano 006, T4.2 (o Grafana). **Status:** rascunho, à espera do ensaio do Gustavo.

## Pré-requisitos

- **Docker** no ar (o Docker Desktop no Windows). No Linux, o passo a passo do zero está em [rodar-no-linux.md](rodar-no-linux.md).
- **Java 21** e **Node 22.22 ou mais novo**.
- **Os dois repositórios lado a lado:** `api/` e `myparking-web/`. O front já instalado com `npm ci --ignore-scripts`.
- **O `.env` da API** preenchido a partir do `.env.example`: as senhas dos bancos, a `TENANT_CREDENTIALS_KEY`, o `JWT_SECRET`, e o `ADMIN_EMAIL` e o `ADMIN_PASSWORD` do Admin da plataforma. O seed do `dev` cria o Admin com eles. O login do Grafana também vem dele: `GRAFANA_ADMIN_USER` e `GRAFANA_ADMIN_PASSWORD`.
- **O Chrome ou o Edge.** O cookie da Sessão (`__Host-session`) funciona em `http://localhost` nos dois, como o teste da análise 004 mostrou (D4). O Safari recusa o cookie ali.
- **Duas janelas de navegador com cookies separados:** uma normal e uma anônima (InPrivate), ou dois perfis do Chrome. Cada navegador guarda uma Sessão só: um login novo na mesma janela encerra a Sessão anterior (RN-06 da análise 003). Com duas janelas, o Admin e o Gestor ficam logados ao mesmo tempo.
- **Três terminais:** a API, o front e um livre para o log e os scripts.

## Preparar o `dev` (antes da apresentação)

1. Pare a API, se estiver no ar (Ctrl+C no terminal dela).
2. Na raiz da API, rode `docs/scripts/zerar-dev.sh`. Ele apaga os volumes do Docker (o autenticador, os bancos de todas as Empresas e os e-mails do Mailpit) e sobe os containers de novo.
3. Suba a API: `./mvnw spring-boot:run`. O seed recria o Admin do `.env`, a demo-a e a demo-b, e manda os Convites dos dois Gestores das demos para o Mailpit.
4. Suba o front: `npm run dev` no `myparking-web`. Ele abre em `http://localhost:5173`.
5. Abra o Mailpit em `http://localhost:8025`.
6. Abra o Grafana em `http://localhost:3000` e entre com o `GRAFANA_ADMIN_USER` do `.env`. Para o dashboard ter histórico, rode `docs/scripts/gerar-trafego.sh` uns minutos antes: ele só faz leituras na demo-a e na demo-b, com um 404 de propósito por rodada.

## O roteiro

### 1. O Admin entra e escolhe a "Plataforma"
- **Faça:** na janela normal, entre com o Admin do `.env`. Na lista de escolha, digite "demo b" na busca e depois apague, para mostrar a busca. Escolha a "Plataforma".
- **Mostre:** o Admin tem um login só e escolhe onde entrar. A busca existe porque a plataforma pode ter milhares de Empresas (ADR 0020).
- **Objetivo:** segurança. O JWT fica num cookie `HttpOnly` (DevTools → Application → Cookies: o `__Host-session` não aparece para o JavaScript), e o `XSRF-TOKEN` volta em todo `POST` como header (ADR 0012).

### 2. Cadastrar uma Empresa
- **Faça:** "Cadastrar Empresa" com um nome, um slug (ex.: `centro-sul`) e um CNPJ válido, com a pontuação.
- **Mostre:** o modal espera o banco ser criado ("Criando o banco…"), e a Empresa aparece ativa. No terminal livre, `docker exec` no `postgres-tenants` com `\l` mostra o banco `parking_centro_sul`.
- **Objetivo:** arquitetura multi-tenant, com um banco por Empresa, criado na hora pelo provisionamento.

### 3. Cadastrar o Gestor e aceitar o Convite
- **Faça:** "Cadastrar Gestor" na linha da Empresa nova. No Mailpit, abra o Convite e clique no link, na janela anônima.
- **Mostre:**
  - o token sai da barra de endereço assim que a página abre (RN-05);
  - as regras da senha conferem enquanto se digita: com "Senh@Curta1", o botão não habilita;
  - o e-mail como senha passa no front, e a API recusa no campo. O front ajuda, e a API decide.
- **Objetivo:** segurança. O token vai no fragmento (`#token=`), que o navegador não manda ao servidor, e a página não envia o `Referer`.

### 4. O Gestor monta a Empresa
- **Faça:** na janela anônima, o Gestor entra direto (uma Empresa só, sem escolha) e cai no Início, ainda vazio. Em Unidades, crie uma Unidade com poucas Vagas (ex.: 1 de carro e 1 de moto, com a Política desligada) e defina a Tabela de preços.
- **Mostre:**
  - a Capacidade e a Política estão na Unidade; a Ocupação não, porque é estado vivo e vem do banco (`unit_capacity`);
  - os valores em reais e o "vigente desde" no fuso do navegador, enquanto a API guarda em UTC;
  - uma nova versão da tabela vira a vigente, e a anterior fica no histórico.
- **Objetivo:** regras de negócio. A Estadia usa a tabela da entrada (RN-06).

### 5. A Equipe
- **Faça:** em Equipe, cadastre um Operador, que aparece com "Convite pendente". Atribua a Unidade a ele. No Mailpit, abra o Convite do Operador numa terceira janela de cookies separados (outro perfil do Chrome, ou o Edge) e defina a senha.
- **Mostre:** o "Convite pendente" some depois da senha (F5 na Equipe); o Admin aparece marcado na Equipe, com o último acesso, se tiver entrado na Empresa.
- **Objetivo:** regras de negócio e segurança. O Operador só alcança as Unidades atribuídas a ele (RN-15 da análise 003).

### 6. Check-in e Checkout
- **Faça:** com o Operador, em Estadias, faça o Check-in de uma placa (ex.: `bra-2e19`, que a API normaliza para `BRA2E19`), escolhendo a marca e o modelo. Tente a mesma placa de novo. Com a Unidade de 1 Vaga de carro, tente um segundo carro: a Unidade está lotada. Depois, o Checkout.
- **Mostre:**
  - a placa repetida dá o erro da API, com o código;
  - o segundo carro recebe "A Unidade está lotada para carros: 1 de 1 Vagas ocupadas." (`409 UNIT_FULL`); no Início, o cartão mostra "0 livres" e "Lotada". Na janela do Gestor, ligue a Política da Unidade; o Check-in do Operador passa, e o Início mostra "2 de 1 ocupadas · 1 acima";
  - o Checkout mostra o valor calculado pela API e quem fez cada etapa;
  - durante a chamada, o botão fica desabilitado, mas a garantia contra o duplo registro é a API (o índice único e a trava).
- **Objetivo:** regras de negócio.

### 7. As provas de isolamento e de permissão
- **Faça:** com o Operador, digite `localhost:5173/equipe` na barra.
- **Mostre:** "Você não tem permissão para esta ação.", com o código, e o Operador continua logado. Esconder o menu era só conforto; quem recusa é a API (`403`).
- **Faça:** com o Operador, digite `/estadias?unidade=<o id de uma Unidade que não é dele>`.
- **Mostre:** "Unidade não encontrada.": a Unidade de outra pessoa responde igual a uma que não existe (`404`), sem revelar que existe.
- **Objetivo:** segurança e isolamento. A Empresa vem só do JWT, e nenhum header a escolhe; o teste `proofs.spec.ts` prova isso com um `X-Tenant-ID` forjado.

### 8. Do erro na tela à causa, no Grafana (plano 006)
O caminho tem três cliques, do sintoma (a mensagem na tela) à causa (a etapa e a consulta da requisição).

- **Faça:** copie o `Código:` do "Unidade não encontrada." do passo 7: é o **Id da requisição**. No Grafana, abra **Explore**, escolha o **Loki** e rode:
  ```
  {service_name="myparking-api"} | requestId="<o código>"
  ```
- **Mostre:** duas linhas, a do acesso (`GET /units/... -> 404`) e a do erro (`404 UNIT_NOT_FOUND`). Abra uma: a Empresa e o id do Usuário vêm como metadados, e nenhuma linha tem senha, token ou e-mail. A linha do erro tem o `trace_id`; a do acesso não tem, porque é escrita depois que o span da requisição fecha (ADR 0025).
- **Faça:** na linha do erro, clique em **Trace: …**. Sem o link, abra o **Tempo** no Explore e busque `{ span.requestId = "<o código>" }`.
- **Mostre:** a cascata da requisição, com o tempo de cada etapa: a segurança (validar o JWT, autorizar), a conexão e a consulta SQL no pool `tenant-<slug da Empresa>`. O SQL aparece com `?` no lugar dos valores: a placa e o e-mail não saem da API (ADR 0026).
- **Faça:** abra **Dashboards → MyParking → MyParking API**. Troque a **Empresa** no topo: primeiro a Empresa nova, depois a demo-a.
- **Mostre:**
  - **RED:** requisições por segundo, a % de erros (o 404 que você provocou aparece no 4xx) e a duração p50/p95/p99 por Empresa. O p95 é aproximado entre as faixas de 50 ms a 2,5 s, escolhidas para a cardinalidade não explodir com milhares de Empresas (ADR 0027);
  - **USE:** os pools `tenant-<slug>` (em uso, esperando, timeouts);
  - **JVM:** memória, threads e GC.
- **Objetivo:** logs e observabilidade. O mesmo id liga a tela, o log, o trace e a métrica. O Grafana junta os dados de todas as Empresas, por isso só a equipe da plataforma entra: login próprio, sem acesso anônimo e porta só local (RN-01 da análise 006). O terminal da API continua com o `[requestId] [Empresa] [Usuário]` em cada linha, como antes.

### 9. A suspensão
- **Faça:** na janela do Admin, suspenda a Empresa nova, com um motivo. Na janela do Gestor, clique em qualquer item do menu.
- **Mostre:** o Gestor vai para o login com "Esta Empresa está suspensa.", e a Sessão dele foi encerrada (RN-07). Reative a Empresa na janela do Admin, e o Gestor entra de novo.
- **Objetivo:** arquitetura multi-tenant. O status da Empresa é conferido em toda requisição, e não só no login.

### 10. Os bastidores do backend (plano 005)
Dois experimentos sem tela, no terminal livre. Servem para as perguntas de arquitetura e de segurança.

**O login da aplicação não consegue `DROP TABLE`** (ADR 0021):
- **Faça:** entre no banco da demo-a como superusuário e assuma o login da aplicação. O `SET ROLE` faz o Postgres conferir os privilégios dele, e não os do superusuário:
  ```bash
  docker exec -it myparking-db-tenants psql -U tenants_admin -d parking_demo_a
  ```
  ```sql
  SELECT tablename, tableowner FROM pg_tables WHERE schemaname = 'public';  -- tudo do parking_demo_a_owner
  SET ROLE parking_demo_a_app;
  SELECT count(*) FROM unit;   -- funciona: a aplicação lê e grava dados
  DROP TABLE stay;             -- ERROR: must be owner of table stay (42501)
  DELETE FROM flyway_schema_history;  -- ERROR: permission denied (42501)
  ```
- **Mostre:** o pool da API usa o `_app`, que só tem `SELECT/INSERT/UPDATE/DELETE`. O dono (`_owner`) não tem login; as migrations rodam como o provisionador, que assume o dono com `SET ROLE` (o `options=-c role=...` do driver). Um SQL injection no pool não apaga tabela. O `TenantPrivilegesIT` prova o mesmo lendo o catálogo.
- **Objetivo:** segurança (menor privilégio) e arquitetura.

**Três instâncias e o `CONNECTION LIMIT`** (ADR 0022):
- **Faça:** `./mvnw verify -Dit.test=ConnectionLimitIT`, ou ao vivo: no `.env`, `MYPARKING_TENANCY_INSTANCES=3`, e três `./mvnw spring-boot:run -Dspring-boot.run.arguments=--server.port=808X` (8080, 8081, 8082). Na subida, o log mostra o limite reaplicado em todas as Empresas.
  ```sql
  SELECT rolname, rolconnlimit FROM pg_roles WHERE rolname LIKE 'parking_%_app';  -- 17 = 3 × 5 + 2
  ```
- **Mostre:** o limite é do servidor e soma as instâncias; o pool é de cada uma. Com o limite antigo (10), a terceira instância recebia `53300 too many connections for role`. Com N = 3, cabem as três, com folga de 2 para um `psql` de emergência.
- **Objetivo:** arquitetura multi-tenant em produção (escala horizontal).

## Depois do ensaio
- **Faça:** rode `npm run e2e` no `myparking-web`, no mesmo `dev`.
- **Mostre:** os 23 testes passam, e o cleanup apaga só o que tem a marca `e2e`, sem tocar na Empresa do ensaio nem nas demos.

## Plano B
- **O Grafana não abre:** a API segue funcionando sem ele, porque o envio é assíncrono e descarta o excesso (ADR 0024). O passo 8 volta a ser pelo terminal: procure o `Código:` na saída da API (Ctrl+F, ou `Select-String` no PowerShell). A linha tem `[requestId] [Empresa] [Usuário]` antes da mensagem.
- **A tela não abre ou o login falha no navegador:** a mesma demonstração pela API, com o `curl`:
  ```bash
  source docs/scripts/login.sh
  login_admin              # o Admin do .env, sem exibir a senha
  choose plataforma
  api GET /platform/tenants
  ```
  O `login.sh` guarda os cookies num arquivo e repete o `XSRF-TOKEN` no header, como o front faz.
- **Um Chrome futuro recusar o cookie `__Host-` em `http://localhost`:** HTTPS no `dev` com o mkcert, a opção B da D4 da análise 004. Ela instala uma autoridade certificadora local; prepare antes, e não durante a apresentação.
