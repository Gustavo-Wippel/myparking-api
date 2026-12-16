# Plano 006: Observabilidade com Grafana (logs, traces e métricas)

- **Análise:** [006](../analises/006-observabilidade-com-grafana.md)
- **ADRs:** [0024](../decisoes/0024-observabilidade-com-opentelemetry-e-grafana.md), [0025](../decisoes/0025-id-da-requisicao-ao-lado-do-traceid.md), [0026](../decisoes/0026-instrumentacao-jdbc-por-pool.md), [0027](../decisoes/0027-latencia-http-em-faixas-fixas.md) (decidido na T4.1)
- **Status:** implementado em 2026-12-16, sem commits, na branch local `feature/006-observabilidade`
- **Branch:** a definir pelo Gustavo. A `feature/005-robustez-e-capacidade` ainda não está na `main`, então a 006 sai dela ou da `main` depois do merge.

## Decisões tomadas no planejamento

- **Ordem:** a ordem acompanha o caminho de um sinal.
  - **Fase 1:** a infraestrutura e o primeiro trace.
  - **Fase 2:** os logs ligados ao trace e os dados que vão em cada sinal.
  - **Fase 3:** a cascata ganha profundidade (SQL e outras threads).
  - **Fase 4:** o que se mostra na apresentação.

  Toda fase termina com algo visível no Grafana.
- **Versões antes de código:** a T1.1 só levanta fatos e não muda nada. Os riscos de versão da análise (o starter do OpenTelemetry com dependências alpha, o `datasource-micrometer` 2.3.1 que pede o Boot 4.1, o actuator, o buffer do appender) se resolvem antes de a primeira dependência entrar no `pom.xml`.
- **Como testar os spans:** a T1.1 escolhe entre o `InMemorySpanExporter` do OpenTelemetry e o `TestObservationRegistry` do Micrometer. As tarefas seguintes usam a escolha para afirmar atributos (`requestId`, `tenant`, nome do pool) sem depender do Grafana.
- **Testes não falam com o Grafana:** no perfil `test`, o envio OTLP fica desligado (RN-04 e requisito não funcional da análise).

## Fase 1: o Grafana de pé e o primeiro trace
Ao fim desta fase: `docker compose up` sobe o Grafana com login, e uma requisição à API aparece como trace no Tempo.

- [x] **T1.1: Levantamento de versões e da forma de testar**
  - **O que:** levantar fatos nas fontes oficiais e registrá-los no "Registro de implementação" deste plano. Sem mudar código. Itens:
    1. as dependências do `spring-boot-starter-opentelemetry` no Boot 4.0.8 e as propriedades exatas: endereço OTLP, amostragem, desligar o envio de cada sinal;
    2. se a métrica `http.server.requests` e o envio OTLP de métricas precisam do actuator;
    3. a versão do `datasource-micrometer` compatível com o Boot 4.0.8, e como ligar o proxy à mão num `DataSource`;
    4. o appender do OpenTelemetry para o Logback: a versão, como instalar no bean `OpenTelemetry`, o `captureMdcAttributes` e o buffer antes da instalação, conferido no código oficial (a análise achou 1000 num fork);
    5. o acessor do MDC na biblioteca *context-propagation* e o embrulho de `ExecutorService`;
    6. as variáveis do `grafana/otel-lgtm` para login, acesso anônimo e o caminho do provisionamento de dashboards;
    7. a forma de testar spans.
  - **Arquivos:** só este plano.
  - **Conceito:** ler o BOM (*Bill of Materials*) do Spring Boot e entender o que ele já gerencia; dependências alpha e como fixá-las.
  - **Aceite:** cada item com a resposta e a fonte. Se o `datasource-micrometer` não tiver versão compatível, a T3.1 volta ao Gustavo antes de começar (ADR 0026).
  - **Verificar:** `./mvnw dependency:tree` de um rascunho local, descartado no fim.

- [x] **T1.2: `grafana/otel-lgtm` no compose**
  - **O que:**
    - um serviço novo no `docker-compose.yml`, com a versão da imagem fixada e um volume;
    - as portas `127.0.0.1:3000` (Grafana), `127.0.0.1:4317` e `127.0.0.1:4318` (OTLP);
    - o login do admin do Grafana vindo do `.env` com `${VAR:?}`, e o acesso anônimo desligado;
    - as variáveis novas no `.env.example`.
  - **Arquivos:** `docker-compose.yml`, `.env.example`.
  - **Conceito:** o que cada peça do LGTM faz (Collector, Loki, Tempo, Prometheus, Grafana); por que prender a porta ao `127.0.0.1`.
  - **Aceite:**
    - sem a variável no `.env`, o `docker compose up` falha com a mensagem;
    - o login padrão `admin/admin` não entra, e o do `.env` entra;
    - abrir o Grafana sem login não mostra dados (RF-02, RN-01, D2, D10).
  - **Verificar:** `docker compose up -d`, depois `curl -s -o /dev/null -w "%{http_code}" http://127.0.0.1:3000/api/datasources` (401 sem login, 200 com o do `.env`).

- [x] **T1.3: Traces HTTP por OTLP**
  - **O que:**
    - as dependências escolhidas na T1.1;
    - o endereço OTLP por variável de ambiente, com o padrão `http://localhost:4318` só no `application-dev.yaml`;
    - a amostragem de 100% no `dev` e a padrão fora dele;
    - o envio desligado no `application-test.yaml`;
    - se entrar o actuator, só o `health` exposto na web;
    - o `service.name` vindo do `spring.application.name` (`myparking-api`).
  - **Arquivos:** `pom.xml`, `application.yaml`, `application-dev.yaml`, `application-test.yaml`.
  - **Conceito:** Micrometer Observation e a ponte para o OpenTelemetry; trace e span; amostragem (*head sampling*); envio em lote (*batch*).
  - **Aceite:**
    - um `GET /auth/me` aparece no Tempo com o span HTTP;
    - com o container parado, a API responde normalmente, e o console mostra no máximo um aviso do exportador por intervalo (RF-01, RF-02, RN-04);
    - `./mvnw verify` verde, sem tentar conexão OTLP.
  - **Verificar:** `docs/scripts/login.sh` e um `curl` autenticado; o Grafana em Explore → Tempo → Search, `service.name = myparking-api`; depois `docker compose stop lgtm` e o mesmo `curl`.

## Fase 2: os logs no Loki, ligados ao trace
Ao fim desta fase: a partir do **Id da requisição**, o Loki mostra todas as linhas da requisição, e o Tempo mostra a cascata. Nenhum sinal carrega dado pessoal.

- [x] **T2.1: Appender OTLP no Logback**
  - **O que:**
    - um `logback-spring.xml` que mantém o console exatamente como hoje (o JSON ECS fora do `dev` e o padrão com `[requestId] [tenant] [user]` no `dev` e nos testes) e acrescenta o appender do OpenTelemetry;
    - o `captureMdcAttributes` só com `requestId`, `tenant` e `user`, nunca `*`, para que uma chave nova no MDC não vaze sem decisão;
    - o key-value do SLF4J (`addKeyValue`) vira atributo;
    - um componente instala o appender no bean `OpenTelemetry`;
    - medir quantas linhas a subida gera com as **Empresas** de demonstração e ajustar o buffer se passar do limite.
  - **Arquivos:** `src/main/resources/logback-spring.xml` (novo), um componente de instalação (em `shared/logging`), os `application*.yaml` se o `logging.structured` mudar de lugar.
  - **Conceito:** appender e a diferença entre o console e o envio; *structured metadata* × *index labels* no Loki; por que uma lista fechada de chaves é mais segura que o `*`.
  - **Aceite:**
    - no Loki, `{service_name="myparking-api"} | requestId="<id>"` traz as linhas da requisição, inclusive a de access log;
    - as linhas dentro do span têm `trace_id`, e o Grafana oferece o atalho para a cascata;
    - a linha do logger `audit` chega com os campos (`tenantId`, `from`, `to`);
    - as migrations da subida chegam ao Loki;
    - o console não mudou: a comparação de uma linha antes e depois é igual (RF-01, RF-07, RN-02, RN-05).
  - **Verificar:** subir a API no `dev`, provocar um erro (um `POST` inválido) e seguir o **Id da requisição** da resposta no Loki.

- [x] **T2.2: O `requestId` e a **Empresa** no span e na métrica**
  - **O que:**
    - uma convenção de observação, ou um `ObservationFilter`, que, no fim da observação HTTP, lê o MDC e acrescenta ao span `requestId`, `tenant` e `user` (alta cardinalidade);
    - na métrica `http.server.requests`, só o `tenant` (baixa cardinalidade), com o valor `none` nas rotas sem **Empresa**;
    - um teste que trava a ordem: o `RequestIdFilter` antes do filtro de observação (ADR 0025).
  - **Arquivos:** `shared/logging/` (a convenção ou o filtro) e um teste de unidade com o registro de teste escolhido na T1.1; um teste da ordem dos filtros.
  - **Conceito:** chaves de baixa e de alta cardinalidade no Micrometer (`lowCardinalityKeyValue` × `highCardinalityKeyValue`); por que o `user` nunca vira rótulo de métrica (ADR 0024).
  - **Aceite:**
    - no Tempo, `{ span.requestId = "<id>" }` acha a cascata da requisição;
    - a métrica tem o rótulo `tenant` com os slugs das **Empresas** de demonstração e `none`, e nunca um id de **Usuário**;
    - se alguém trocar a ordem dos filtros, o teste falha (RF-03, RN-03, RN-05, D7).
  - **Verificar:** `./mvnw test -Dtest=*Observation*`; no Grafana, Explore → Tempo com TraceQL e Explore → Prometheus com `http_server_requests_seconds_count` agrupado por `tenant`.

- [x] **T2.3: O detalhe dos erros do Postgres fora dos sinais**
  - **O que:** `logServerErrorDetail=false` nas três URLs JDBC: a do autenticador (`application*.yaml`), a do provisionador (`ProvisionerDataSourceConfig`/propriedades) e a dos pools das **Empresas** (`TenantDataSourceFactory`, ao lado do `ApplicationName`).
  - **Arquivos:** `application*.yaml`, `tenancy/routing/TenantDataSourceFactory.java`, o config do provisionador e um IT novo.
  - **Conceito:** a mensagem de erro do servidor como canal de vazamento de dados (OWASP: *Logging Cheat Sheet*, dados que não devem ir para log); cortar na origem × filtrar no destino.
  - **Aceite:** um IT insere duas vezes o mesmo e-mail direto pelo `DataSource` do autenticador, e a exceção cita a constraint, mas não o e-mail. O mesmo vale para uma placa num banco de **Empresa** (RN-02, D12).
  - **Verificar:** `./mvnw verify -Dit.test=ServerErrorDetailIT`

## Fase 3: SQL e outras threads na cascata
Ao fim desta fase: a cascata de uma requisição mostra cada consulta, com o pool da **Empresa**, e o trabalho feito em outra thread.

- [x] **T3.1: Proxy JDBC em cada pool**
  - **O que:**
    - o `datasource-micrometer` na versão da T1.1, com o proxy automático do starter desligado;
    - um único lugar que embrulha um `DataSource` com o proxy de observação, usado pelo `TenantDataSourceFactory` (cada pool `tenant-<slug>`), pelo bean do autenticador e pelo do provisionador;
    - o nome do pool no span;
    - o texto da consulta com `?` e os valores desligados;
    - as observações de `FETCH` desligadas se poluírem a cascata.
  - **Arquivos:** `pom.xml`, `shared/config/AuthDataSourceConfig.java`, `tenancy/provisioning/ProvisionerDataSourceConfig.java`, `tenancy/routing/TenantDataSourceFactory.java`, um helper novo em `shared/observability` (ou equivalente), testes.
  - **Conceito:** instrumentação por proxy e onde colocá-lo; por que o proxy na frente de um `AbstractRoutingDataSource` quebra (ADR 0026).
  - **Aceite:**
    - a API sobe, e o `TenantRoutingDataSource` continua o mesmo objeto;
    - o provisionamento de uma **Empresa** nova termina `ACTIVE`, e o `unwrap(PGConnection.class)` funciona com o proxy;
    - um teste confere que o span de um `INSERT` de **Estadia** tem o nome do pool e não tem a placa (RF-04, RN-02, ADR 0026);
    - o `TenantIsolationIT` continua verde.
  - **Verificar:** `./mvnw verify`; no Tempo, a cascata de um Check-in com os spans de SQL em `tenant-<slug>`.

- [x] **T3.2: Métricas dos pools das Empresas**
  - **O que:** o `TenantDataSourceFactory` liga o `MetricsTrackerFactory` do Hikari ao `MeterRegistry`. Quando o cache despeja e fecha um pool (ADR 0022), as métricas dele saem do registro.
  - **Arquivos:** `tenancy/routing/TenantDataSourceFactory.java`, `TenantRoutingDataSourceTest` (ou um teste novo).
  - **Conceito:** o método USE aplicado a um pool (conexões ativas, ociosas, pendentes, timeouts); por que métrica de recurso que some precisa ser removida (séries "fantasmas").
  - **Aceite:**
    - depois de uma requisição da **Empresa** `acme`, existem `hikaricp_connections_*{pool="tenant-acme"}`;
    - depois do despejo forçado no teste, elas não existem mais (RF-06).
  - **Verificar:** `./mvnw test -Dtest=TenantRoutingDataSourceTest`; no Prometheus do Grafana, `hikaricp_connections_active` por `pool`.

- [x] **T3.3: Propagação de contexto entre threads**
  - **O que:**
    - um bean `ContextPropagatingTaskDecorator`, que o Boot aplica ao `applicationTaskExecutor`;
    - o acessor do MDC registrado para `requestId`, `tenant` e `user`;
    - o executor de criação de pools do `TenantRoutingDataSource` embrulhado pela biblioteca *context-propagation*;
    - a remoção das cópias manuais do MDC no `PasswordService.sendInBackground` e no `TenantRoutingDataSource.withContext`, se a propagação as cobrir;
    - um span próprio para o envio do e-mail, se a cascata não mostrar o envio.
  - **Arquivos:** `shared/config/` (o decorator e o acessor), `platform/auth/PasswordService.java`, `tenancy/routing/TenantRoutingDataSource.java`, testes.
  - **Conceito:** propagação de contexto (seção 6 da análise e "Para estudar"); `ThreadLocal` em pool de threads e em virtual threads.
  - **Aceite:**
    - a cascata de um "esqueci a senha" mostra o envio do e-mail como filho do span da requisição;
    - a primeira requisição de uma **Empresa** depois do despejo mostra a criação do pool e a verificação de integridade na cascata;
    - as linhas de log das duas threads têm o mesmo `requestId` e o mesmo `trace_id` da requisição;
    - um teste confere que a thread do executor sai limpa, sem MDC e sem span da tarefa anterior (RF-05, D9).
  - **Verificar:** `./mvnw test`; no Tempo, um `POST` de redefinição de senha e o e-mail no Mailpit.

## Fase 4: o dashboard e a demonstração
Ao fim desta fase: um dashboard pronto abre sozinho no Grafana, e o roteiro da apresentação mostra o caminho da tela de erro até a cascata.

- [x] **T4.1: Dashboard provisionado**
  - **O que:** um dashboard em JSON no repositório, carregado pelo provisionamento de arquivos do Grafana, com três grupos e uma variável `tenant` no topo:
    - **RED por Empresa:** requisições por segundo, a taxa de erros 5xx e 4xx, e a latência p50/p95/p99;
    - **USE dos pools:** conexões ativas, ociosas e pendentes, e os timeouts;
    - **JVM:** memória heap, threads e GC.
  - **Arquivos:** `docker/grafana/dashboards/myparking.json` (novo) e o volume no `docker-compose.yml`.
  - **Conceito:** os métodos RED e USE; percentis × média; `rate()` no PromQL.
  - **Aceite:** depois de `docker compose down` e `up`, o dashboard está lá. Trocar a variável `tenant` filtra todos os painéis RED e de pool (RF-06, RN-03, D5).
  - **Verificar:** gerar tráfego nas duas **Empresas** de demonstração (um laço de `curl` com o `login.sh`) e abrir o dashboard.

- [x] **T4.2: Roteiro da demonstração e documentação**
  - **O que:**
    - em `docs/apresentacao.md`, o roteiro: provocar um erro no front, copiar o "Código:" (o **Id da requisição**), achar as linhas no Loki, abrir a cascata no Tempo (com o SQL em `tenant-<slug>`) e mostrar o dashboard por **Empresa**;
    - o `CLAUDE.md` ganha o Grafana no contexto técnico (porta, login no `.env`);
    - um `docs/scripts/` para gerar tráfego, se a T4.1 mostrar que ajuda.
  - **Arquivos:** `docs/apresentacao.md`, `CLAUDE.md`, `docs/scripts/*`.
  - **Conceito:** contar a história da observabilidade: do sintoma (o erro na tela) à causa (a etapa lenta ou a consulta que falhou).
  - **Aceite:**
    - o roteiro, seguido do zero, chega à cascata em menos de 1 minuto;
    - nenhum passo exige ver dados de uma **Empresa** fora do Grafana da plataforma (RF-03, RN-01, RN-05);
    - `./mvnw verify` verde.
  - **Verificar:** seguir o roteiro com o `dev` recém-subido.

## Para estudar (apresentação do PDI)
Tópicos que o Gustavo marcou para estudar antes de apresentar.

- **Propagação de contexto entre threads** (D9 da análise, T3.3). Copiar o MDC à mão leva o **Id da requisição** para os logs da outra thread, mas não leva o span. Sem a propagação, o envio do e-mail e a criação do pool ficam fora da cascata, num trace órfão. A explicação completa, com a analogia do revezamento, está na seção 6 da análise. Pontos para dominar:
  - por que copiar o MDC leva o id para os logs, mas não leva o span para a cascata;
  - o que o `ContextPropagatingTaskDecorator` faz com cada tarefa (a foto antes, a restauração e a limpeza depois);
  - por que as nossas chaves de MDC precisam de um acessor registrado;
  - a pergunta de entrevista: "o `traceId` some no `@Async`. Por quê, e como resolve?"

## Rastreabilidade
| Requisito | Tarefas |
|---|---|
| RF-01 | T1.3, T2.1 |
| RF-02 | T1.2, T1.3 |
| RF-03 | T2.2, T4.2 |
| RF-04 | T3.1 |
| RF-05 | T3.3 |
| RF-06 | T3.2, T4.1 |
| RF-07 | T2.1 |
| RN-01 | T1.2, T4.2 |
| RN-02 | T2.1, T2.3, T3.1 |
| RN-03 | T2.2, T4.1 |
| RN-04 | T1.3 |
| RN-05 | T2.1, T2.2, T4.2 |

## Registro de implementação
(preenchido por /implementar: data, tarefa, resumo, commit)

| Data | Tarefa | Resumo |
|---|---|---|
| 2026-12-16 | T1.1 | Fatos levantados no BOM do Boot 4.0.8 e nos jars:<br>• `spring-boot-starter-opentelemetry` traz OTel 1.55.0, micrometer-tracing 1.6.7, context-propagation 1.2.1 e o registro OTLP. **Não precisa do actuator.**<br>• Propriedades: `management.opentelemetry.tracing.export.otlp.endpoint`, `management.opentelemetry.logging.export.otlp.endpoint`, `management.otlp.metrics.export.url` (as `management.otlp.tracing/logging.*` estão obsoletas, com nível `error`). Para desligar: `management.tracing.export.enabled`, `management.logging.export.otlp.enabled`, `management.otlp.metrics.export.enabled`.<br>• `datasource-micrometer` **2.2.1**, só o módulo principal, sem o starter. Ele usa micrometer-tracing 1.6.x e resolve o risco do ADR 0026. API: `DataSourceObservationListener(registry)`, `setIncludeParameterValues(false)` e os handlers `Query/Connection/ResultSetTracingObservationHandler(tracer)`.<br>• Appender `opentelemetry-logback-appender-1.0` **2.21.0-alpha** (instrumentation-api 2.21.0 sobre o SDK 1.55.0). Tem `install(OpenTelemetry)`, `setCaptureMdcAttributes(String)`, `setCaptureKeyValuePairAttributes` e `setNumLogsCapturedBeforeOtelInstall`; o padrão do buffer ainda falta conferir na T2.1.<br>• Context-propagation: `Slf4jThreadLocalAccessor(String...)` e `ContextExecutorService.wrap`.<br>• `grafana/otel-lgtm:0.43.0`: entra **anônimo como Admin** por padrão (`run-grafana.sh`); os dados ficam em `/data`. Os datasources já vêm ligados: o `trace_id` do Loki abre o Tempo, e o Tempo abre o Loki.<br>• Para testar spans: `TestObservationRegistry` (`micrometer-observation-test`). |
| 2026-12-16 | T1.2 | Serviço `lgtm` no compose: `GF_AUTH_ANONYMOUS_ENABLED=false`, login do `.env` (`GRAFANA_ADMIN_USER`/`PASSWORD`, também no `.env.example`), portas no 127.0.0.1, volume `lgtm-data:/data` e provisionamento da pasta "MyParking" (`docker/lgtm/`). Verificado: sem login 401, `admin/admin` 401, o login do `.env` 200, e `docker compose config` sem a senha falha com a mensagem. |
| 2026-12-16 | T1.3 | O starter e o `micrometer-observation-test` no `pom.xml`. As propriedades OTLP no `application.yaml` (desligado por padrão, com `OTLP_EXPORT_ENABLED` e `OTLP_ENDPOINT`), no `-dev` (ligado, 100%, métricas a cada 10 s) e no `-test` (desligado). **Diferença do plano:** o endereço padrão `http://localhost:4318` ficou no `application.yaml`, e não só no `-dev`, porque fora do `dev` o envio já sai desligado.<br>Verificado:<br>• o login do Admin e o `GET /auth/me` aparecem no Tempo como `http get /auth/me`, `http post /auth/login` e `http post /auth/login/tenant`, com `service.name=myparking-api`;<br>• com o `lgtm` parado, cinco `GET /auth/me` deram 200. O console mostrou um aviso de métricas a cada 10 s e um erro do lote de spans (com o *stack trace* do `ConnectException`), dentro do "no máximo um por intervalo";<br>• `./mvnw verify` com 307 testes passando, com o `lgtm` parado, e nenhuma linha de OTLP na saída. |
| 2026-12-16 | T2.1 | `logback-spring.xml` novo: o console vem dos mesmos arquivos do Boot (`console-appender.xml` no `dev` e nos testes, `structured-console-appender.xml` nos outros perfis), mais o appender `OTEL` com `captureMdcAttributes=requestId,tenant,user` e `captureKeyValuePairAttributes=true` (que vem desligado por padrão). O `OpenTelemetryAppenderInstaller` (em `shared/logging`) chama o `install` na subida, como na documentação do Boot (Actuator, Loggers, OpenTelemetry). O appender `2.21.0-alpha` entrou no `pom.xml` com a versão numa propriedade.<br>**Mudança de lugar:** a escolha entre texto e JSON passou da propriedade `logging.structured.format.console` para o perfil, no `logback-spring.xml`, porque o Logback não tem `if` sem o Janino. O `console: ""` saiu do `-dev` e do `-test`; o `ecs` ficou no `application.yaml`.<br>**Buffer:** o padrão do jar oficial é 1.000 (conferido no bytecode). A subida do `dev` gera 57 linhas até o `Started`, e as migrations das Empresas rodam depois, num `ApplicationRunner`. Fica o padrão.<br>Verificado:<br>• o console não mudou: a linha de access log antes e depois é igual, tirando os valores de cada execução; sem o perfil `dev`, o console sai em JSON ECS;<br>• no Loki, `{service_name="myparking-api"} \| requestId="<id do 400>"` trouxe o access log e o `400 VALIDATION_ERROR`, com `requestId` e `user`. A linha do erro tem `trace_id` e `span_id`, e o datasource do Loki liga o `trace_id` ao Tempo. A de access log não tem `trace_id`, como o ADR 0025 previu;<br>• o logger `audit` chegou com `tenantId`, `slug`, `from` e `to` (o cadastro de uma Empresa `e2e-obs-*`, apagada depois pelo `limpar-e2e.sh`);<br>• as migrations chegaram, e até a primeira linha da subida ("Starting ApiApplication") chegou, pelo buffer;<br>• `./mvnw verify` com 307 testes passando, sem nenhuma linha de OTLP. |
| 2026-12-16 | T2.2 | `RequestContextObservationFilter` (um `ObservationFilter` em `shared/logging`, aplicado pelo Boot a todo bean do tipo): no fim da observação HTTP do servidor, lê o MDC e põe o `tenant` como chave de baixa cardinalidade (`none` sem Empresa), e o `requestId` e o `user` como chaves de alta cardinalidade (só no span). As outras observações ficam como estão. Conferido nos jars: o filtro de observação do Boot tem a ordem `HIGHEST_PRECEDENCE + 1`, logo depois do `RequestIdFilter`.<br>**Achado:** o registro OTLP do Micrometer usa milissegundos, e a métrica chegava como `http_server_requests_milliseconds_*`. Com `management.otlp.metrics.export.base-time-unit: seconds` no `application.yaml`, ela segue a convenção do Prometheus (`http_server_requests_seconds_*`), a que o plano usa.<br>Testes: `RequestContextObservationFilterTest` (3, com o `TestObservationRegistry`) e `RequestContextObservationIT` (2, numa requisição de verdade, comparando o `requestId` do span com o header `X-Request-ID`). **Mutação conferida:** com o `RequestIdFilter` em `HIGHEST_PRECEDENCE + 2`, os dois testes do IT falham.<br>Verificado no Grafana:<br>• `{ span.requestId = "<id>" }` no Tempo achou o trace `http get /units` da demo-b;<br>• `sum by (tenant) (http_server_requests_seconds_count)` trouxe `none`, `demo-a` e `demo-b`. Os rótulos da métrica são `error, exception, method, outcome, service_name, status, tenant, uri` (mais o `job`), sem Usuário;<br>• `./mvnw verify` com 338 testes de unidade e 309 de integração passando, sem mensagem do exportador OTLP. |
| 2026-12-16 | T2.3 | `logServerErrorDetail=false` em todos os caminhos de conexão: o autenticador (`spring.datasource.hikari.data-source-properties`, que vale também para o Flyway dele e para os testes, que só trocam a URL), o provisionador (`ProvisioningProperties.jdbcUrl`, que o `TenantFlyway` também usa), os pools das Empresas (`TenantDataSourceFactory`) e as migrations das Empresas na subida (`TenantMigrator`). **Diferença do plano:** o plano citava três URLs; o `TenantMigrator` é um quarto caminho, e entrou. O nome da restrição continua na primeira linha da mensagem, então a tradução da corrida em 409 (que o Hibernate faz pela mensagem) segue funcionando.<br>Teste novo: `ServerErrorDetailIT`, com um e-mail repetido direto pelo pool do autenticador e uma Estadia em aberto copiada direto num pool da `TenantDataSourceFactory`. A exceção cita `uk_app_user_email` e `ux_stay_open_plate`, mas não o e-mail nem a placa. **Mutação conferida:** sem o ajuste, os dois testes falham. O `ProvisioningPropertiesTest` ganhou o parâmetro novo na URL.<br>Verificado: `./mvnw verify` com 338 testes de unidade e 311 de integração passando. |
| 2026-12-16 | T3.1 | `datasource-micrometer` 2.2.1 (só o módulo principal; sem o starter, não há proxy automático). Um lugar só põe o proxy: `shared/observability/JdbcObservation.observe(dataSource, nome)`, com `includeParameterValues=false` e só as observações de conexão e de consulta. A leitura do resultado (`RESULT_SET`) ficou desligada de saída: a cascata de um Check-in já tem 15 spans de consulta, e um span por leitura dobraria isso sem informação nova. Os handlers de tracing (`JdbcObservationConfig`) têm `@Order(0)`, antes do handler genérico do Boot (`2147482647`, conferido no jar). O `HikariJdbcObservationFilter` põe o nome do pool na conexão.<br>Os três lugares:<br>- as Empresas: a fábrica devolve um `TenantPool(hikari, connections)`; o roteador guarda o par, usa o Hikari para contar e fechar (ADR 0022) e tira as conexões do proxy;<br>- o autenticador: o bean virou `authPool` (o Hikari, `defaultCandidate = false`, onde o `@ConfigurationProperties` liga) e `authDataSource` (`@Primary`, o proxy, usado pelo JPA e pelo Flyway);<br>- o provisionador, com o `unwrap(PGConnection.class)` repassado pelo proxy: todo `createTenant` dos testes termina `ACTIVE`.<br>A verificação de integridade passa pelo proxy e aparece na cascata. O roteador não tem proxy.<br>Testes: `JdbcObservationIT` (o INSERT da Estadia em `tenant-<slug>`, com `?`, sem `jdbc.params` e sem a placa; as consultas do autenticador em `auth`; o bean `tenantDataSource` é exatamente um `TenantRoutingDataSource`). **Mutação conferida:** com os valores ligados, o teste da placa falha. O `TenantRoutingDataSourceTest` e o `TenantDataSourceFactoryIntegrityTest` foram adaptados ao `TenantPool`.<br>Verificado:<br>- `./mvnw verify` com 338 testes de unidade e 314 de integração passando (`TenantIsolationIT` 15/15), 0 linhas do exportador;<br>- no `dev`, a cascata de um Check-in numa Empresa e2e no Tempo: as consultas da Sessão e da Empresa em `auth` e as da Estadia em `tenant-e2e-sql-…`, com `insert into stay (...)`; a placa e `jdbc.params` não aparecem no trace. |
| 2026-12-16 | T3.2 | A `TenantDataSourceFactory` liga um `MicrometerMetricsTrackerFactory` (um só, criado com o `MeterRegistry`) em cada pool. O `close()` do Hikari 7.0.2 remove os medidores do registro (conferido no bytecode do `MicrometerMetricsTracker.close`).<br>Teste novo: `TenantPoolMetricsIT`. Uma requisição da Empresa publica `hikaricp.connections.*{pool=tenant-<slug>}` com o máximo 5. O `close()` de um pool (o que o despejo faz; o despejo chamar o `close()` já é coberto pelo `TenantRoutingDataSourceTest`) remove todos os medidores daquele pool. **Diferença do plano:** o despejo não é forçado pelo roteador do Spring, cujos métodos de teste são do pacote; o teste cobre o `close()`, e o teste de unidade cobre o despejo. **Mutação conferida:** sem o `setMetricsTrackerFactory`, os dois testes falham.<br>**Limite conhecido:** o Micrometer identifica um medidor pelo nome e pelas tags, então dois pools vivos com o mesmo nome dividem os medidores. Isso só acontece se um pool despejado ainda espera uma conexão esquecida (o caso do WARN "conexão esquecida?") enquanto um novo pool da mesma Empresa já foi criado; quando o antigo fecha, o novo fica sem métricas até ser despejado também.<br>Verificado no `dev`: o Prometheus tem `hikaricp_connections_max` com `pool=auth` 10 e `pool=tenant-e2e-sql-…` 5; as métricas do pool `auth` continuam com o autenticador atrás do proxy. |
| 2026-12-16 | T3.3 | `shared/config/ContextPropagationConfig`: um bean `ContextPropagatingTaskDecorator` (o Boot 4.0.8 aplica o `TaskDecorator` do contexto ao `applicationTaskExecutor`, conferido no jar) e o `Slf4jThreadLocalAccessor` registrado no `ContextRegistry` só com `requestId`, `tenant` e `user`. Registrar de novo substitui pela chave `cp.slf4j` (conferido no bytecode), então vários contextos de teste não somam acessores. O acessor da observação atual já vem do Micrometer.<br>Cópias manuais removidas:<br>- no `PasswordService.sendInBackground`, o `getCopyOfContextMap`/`setContextMap`/`clear`;<br>- no `TenantRoutingDataSource`, o `withContext` agora aplica uma foto (`ContextSnapshotFactory.captureAll()`) com `setThreadLocals()` num try-with-resources, que devolve à thread o que ela tinha.<br>**Diferença do plano:** a foto embrulha só a tarefa de criação, e não o executor do Caffeine. O Caffeine usa o mesmo executor para o despejo e para a manutenção, e o fechamento de um pool levaria o `requestId` de uma requisição qualquer.<br>O `TenantContext` fica de fora de propósito: quem precisa da Empresa em outra thread a recebe como parâmetro. O e-mail ganhou um span próprio (`myparking.mail.send`, "mail send", com o assunto e sem o destinatário) no `EmailSender`, porque o `JavaMailSender` não é instrumentado. `AuthenticatedUserMdcFilter` ficou público para expor a chave `user`.<br>Teste novo: `ContextPropagationIT` (3): a verificação de integridade do pool novo sob a requisição HTTP; o span do e-mail sob a requisição, em outra thread, com o mesmo `requestId` do header; e a thread de um executor de 1 thread limpa para a tarefa seguinte, sem MDC, sem trace e sem observação, e sem levar uma chave do MDC fora das três. **Mutações conferidas:** sem o decorator (`runnable -> runnable`), os testes do e-mail e da thread limpa falham; sem a foto no roteador, o teste da integridade falha.<br>Verificado:<br>- `./mvnw verify` com 338 testes de unidade e 319 de integração passando (inclui a T3.2), 0 linhas do exportador;<br>- no `dev`, a cascata de um `POST /auth/password-reset` tem o `mail send` sob o `secured request`. As linhas "E-mail enviado" e "Link de redefinição enviado" (thread `task-1`) têm o mesmo `requestId` e o mesmo `trace_id` no Loki;<br>- o `POST /auth/login/tenant`, a primeira requisição da Empresa depois do reinício, mostra a conexão `tenant-…` e a consulta de integridade na cascata, e o log "Pool … criado" (thread virtual) tem o `requestId`. Na rodada da T3.1, antes da propagação, a mesma verificação aparecia como um trace órfão "connection";<br>- a Empresa e o Operador e2e foram removidos pelo `limpar-e2e.sh`. |
| 2026-12-16 | T4.1 | **Decisão nova (ADR 0027, escolha do Gustavo: B):** a latência HTTP em seis faixas fixas (`management.metrics.distribution.slo[http.server.requests]: 50ms,100ms,250ms,500ms,1s,2500ms`), e não nas ~50 automáticas: são 7 séries por combinação de rota, método e status, dentro da regra de cardinalidade do 0024. Antes, o Prometheus só tinha `le="+Inf"`, sem percentis. Usei `2500ms` porque o formato simples de duração do Spring não aceita `2.5s`. A D5 da análise aponta para o ADR.<br>O dashboard `docker/lgtm/dashboards/myparking.json` (uid `myparking-api`) fica na pasta já provisionada na T1.2. **Diferença do plano:** o plano dizia `docker/grafana/dashboards/`; o volume e o provider existiam em `docker/lgtm/` desde a T1.2. Ele tem a variável `tenant` (Empresa: várias, com "All" = `.*`) e três linhas:<br>- **RED:** quatro números de destaque (req/s, % de 5xx, p95, % abaixo de 250 ms); req/s por Empresa; % de 5xx (vermelho) e de 4xx (laranja); p50/p95/p99 em tons de um mesmo azul; p95 por Empresa;<br>- **USE:** conexões em uso, esperando conexão, timeouts, ociosas e o tempo médio para obter conexão, por `pool=tenant-<slug>`, mais o `auth`;<br>- **JVM:** heap usada e reservada, threads e pausas do GC.<br>Escolhas visuais (skill de visualização): um eixo por painel; a cor segue a Empresa (`palette-classic-by-name`), e não a posição da série; as cores de status só no 5xx e no 4xx; linhas de 2 px; legenda em tabela com o último valor e o máximo. Nos painéis de erro, `or vector(0)` mostra 0% quando não há 5xx, em vez de "No data".<br>Script novo: `docs/scripts/gerar-trafego.sh [rodadas] [empresas...]`, só com leituras e um 404 de propósito por rodada.<br>Verificado:<br>- com 40 rodadas em demo-a e demo-b, cada consulta do dashboard roda no Prometheus com "All" e com `demo-a` e devolve dados. O filtro reduz req/s, p95 e pools à Empresa escolhida (4,0 req/s em demo-a × 7,1 no total), e o 4xx fica em 20% (o 404 de propósito);<br>- os buckets chegam como `le` 0.05 a 2.5 e `+Inf`;<br>- depois de recriar o container `lgtm` (`docker compose rm -sf lgtm` e `up -d lgtm`, sem derrubar os bancos), o dashboard volta provisionado, na pasta MyParking;<br>- não conferido: o visual dos painéis, porque o Grafana não tem o plugin de renderização de imagens e a conferência foi pelas consultas. |
| 2026-12-16 | T4.2 | `docs/apresentacao.md`:<br>- o passo 8 virou "Do erro na tela à causa, no Grafana": o `Código:` do 404 do passo 7, a busca `{service_name="myparking-api"} \| requestId="…"` no Loki, o clique em "Trace: …" (o campo derivado do Loki) ou a busca `{ span.requestId = "…" }` no Tempo, e o dashboard com a troca de Empresa;<br>- os pré-requisitos ganharam o login do Grafana do `.env`, e a preparação ganhou o passo 6: abrir o Grafana e rodar o `gerar-trafego.sh`;<br>- o Plano B ganhou "o Grafana não abre" (o caminho antigo, pelo terminal).<br>O `CLAUDE.md` ganhou a observabilidade no contexto técnico: a porta, o login, os pools no SQL, o dashboard e o script. O `gerar-trafego.sh` saiu na T4.1.<br>O roteiro só usa o Grafana da plataforma, sem `psql` nem dados de Empresa fora dele (RN-01, RN-05).<br>Verificado:<br>- no `dev`, o caminho do roteiro com um `GET /units/0` na demo-a. O Loki trouxe as duas linhas (acesso sem `trace_id`; erro `404 UNIT_NOT_FOUND` com `trace_id`, `tenant` e `user`), e o campo derivado `trace_id` → Tempo está configurado. O trace mostra a validação do JWT, a autorização e a consulta em `tenant-demo-a`, com `?`;<br>- `./mvnw verify` com 338 testes de unidade e 319 de integração passando, com as faixas de latência do ADR 0027 na configuração, e 0 linhas do exportador;<br>- não medido por uma pessoa: o "menos de 1 minuto" do aceite. São três passos (colar o código, clicar no trace, abrir o dashboard), e o tempo fica para o ensaio do Gustavo. |
