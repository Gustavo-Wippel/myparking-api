# Plano 001: Multi-tenant (banco por Empresa)

- **Análise:** [001](../analises/001-multi-tenant.md)
- **ADRs:** [0001](../decisoes/0001-banco-por-empresa.md), [0002](../decisoes/0002-roteamento-sem-fallback.md), [0003](../decisoes/0003-identificacao-da-empresa-e-nome-do-banco.md), [0004](../decisoes/0004-menor-privilegio-nos-bancos.md), [0005](../decisoes/0005-respostas-de-erro-de-empresa.md), [0006](../decisoes/0006-ciclo-de-vida-da-empresa.md), [0007](../decisoes/0007-empresa-presa-em-provisionamento.md)
- **Status:** em andamento

> Convenção: cada tarefa inclui os próprios logs e o próprio tratamento de erros; nada disso fica para o fim.

## Decisões tomadas no planejamento
- **P1:** o usuário de cada **Empresa** tem `CONNECTION LIMIT 10`, e o pool da aplicação fica abaixo disso (ADR 0004).
- **P2:** a tabela técnica `tenant_metadata` fica **no banco da Empresa**, porque é lida para provar que a requisição chegou ao banco certo. Ao abrir o pool, a API confere se o slug gravado nela bate com o cadastro; se não bater, a **Empresa** fica indisponível (`503`) e é gerado um log de alerta. O Gustavo cogitou colocá-la no autenticador, mas aí ela não provaria o roteamento.
- **P3:** uma **Empresa** em `PROVISIONING` ou `FAILED` responde `503 TENANT_UNAVAILABLE` (ADR 0005).
- **P4:** a chave da plataforma ausente ou inválida responde `401 PLATFORM_KEY_INVALID`, com comparação em tempo constante (ADR 0005).
- **P5:** slug ou CNPJ duplicado responde `409 TENANT_ALREADY_EXISTS` (ADR 0005).
- **P6:** a ordem e o tamanho das tarefas ficam como estão; uma tarefa grande demais é dividida durante a implementação.
> Pacotes: `shared` (erros, logs, configuração comum), `platform` (cadastro e gestão de **Empresas**, no autenticador), `tenancy` (contexto, roteamento e provisionamento), `tenant` (entidades do banco da **Empresa**).

## Fase 0: Ambiente com menor privilégio
Ao fim desta fase: os dois servidores sobem sem bancos de demonstração, e a API se conecta ao autenticador com um usuário que não é superusuário.

- [x] **T0.1: Scripts de inicialização dos servidores**
  - **O que:**
    - `postgres-auth`: um script cria o `parking_auth_app` (`LOGIN`, sem `SUPERUSER`) como dono do banco `autenticador`.
    - `postgres-tenants`: o script atual (`tenant_demo_a` e `tenant_demo_b`) é removido. Um novo cria o `parking_provisioner` com `CREATEDB CREATEROLE`, sem `SUPERUSER`.
    - As senhas vêm de variáveis de ambiente do compose, com um `.env.example` versionado e o `.env` no `.gitignore`.
  - **Arquivos:** `docker-compose.yml`, `docker/postgres-auth/init/*.sh`, `docker/postgres-tenants/init/*.sh`, `.env.example`, `.gitignore`, `.gitattributes`
  - **Conceito:** atributos de usuário do PostgreSQL; superusuário só na inicialização; segredos fora do repositório.
  - **Aceite:** `\du` mostra os dois usuários com os atributos corretos e nenhum dos dois é superusuário; não existe mais nenhum banco `tenant_demo_*`. (ADR 0004)
  - **Verificar:** `docker compose down -v && docker compose up -d`; `docker exec myparking-db-tenants psql -U tenants_admin -d postgres -c '\du'`

- [x] **T0.2: Perfis e configuração da API**
  - **O que:**
    - `application.yaml` com a configuração comum, `application-dev.yaml` com padrões locais e perfil `dev` ativo no desenvolvimento.
    - A API passa a usar `parking_auth_app`. Os segredos ficam em variáveis de ambiente (`AUTH_DB_PASSWORD`, `PROVISIONER_DB_PASSWORD`). As chaves `TENANT_CREDENTIALS_KEY` e `PLATFORM_KEY` entram nas tarefas que as usam (T2.1 e T2.5).
    - Corrigir a dependência `org.jetbrains:annotations` com `<version>RELEASE</version>` no `pom.xml`, que deixa o build imprevisível.
  - **Arquivos:** `src/main/resources/application.yaml`, `application-dev.yaml`, `pom.xml`
  - **Conceito:** perfis do Spring; configuração externa e variáveis de ambiente; build reproduzível.
  - **Aceite:** a API sobe no perfil `dev` e o `/database-test` responde conectado como `parking_auth_app`.
  - **Verificar:** `./mvnw spring-boot:run`; `curl localhost:8080/database-test`

## Fase 1: Infraestrutura base
Ao fim desta fase: JPA e Flyway funcionando no autenticador, a tabela de **Empresas** criada, erros padronizados e logs com `requestId`.

- [x] **T1.1: JPA e Flyway no autenticador**
  - **O que:**
    - Adicionar Spring Data JPA, o starter do Flyway e o módulo do Flyway para PostgreSQL. **Primeiro passo: verificar a compatibilidade com o Spring Boot 4.0.8** (risco da análise).
    - Configurar a unidade de persistência do autenticador de forma explícita (pacote `platform`).
    - Flyway lendo `db/migration/autenticador`.
    - `spring.jpa.open-in-view=false`.
  - **Arquivos:** `pom.xml`, `shared/config/AuthDataSourceConfig.java`, `application.yaml`
  - **Conceito:** `EntityManagerFactory` e unidade de persistência; por que configurá-la explicitamente quando vai existir uma segunda; o que o `open-in-view` faz e por que desligá-lo.
  - **Aceite:** a API sobe e a `flyway_schema_history` existe no `autenticador`; sem a `AUTH_DB_PASSWORD` (ou com ela errada), a API **não sobe**, porque o Flyway conecta no boot e fecha o achado de *fail fast* da T0.2. (RF-04)
  - **Verificar:** `./mvnw spring-boot:run`; `psql ... -c '\dt'` no autenticador

- [x] **T1.2: Tabelas e entidade `Tenant`**
  - **O que:**
    - Migration `V1__tenant.sql` com as tabelas:
      - `tenant`: `id` UUID, `slug` único, `name`, `cnpj` único, `status`, `db_host`, `db_port`, `db_name`, `db_username`, `db_password_encrypted`, `version`, datas.
      - `tenant_status_history`.
    - Entidade `Tenant` com `@Version`, enum `TenantStatus`, entidade `TenantStatusHistory` e repositórios.
  - **Arquivos:** `db/migration/autenticador/V1__tenant.sql`, `platform/Tenant.java`, `platform/TenantStatus.java`, `platform/TenantStatusHistory.java`, `platform/TenantRepository.java`
  - **Conceito:** mapeamento JPA (`@Entity`, `@Enumerated`, UUID); `@Version`; por que o histórico é uma tabela separada.
  - **Aceite:** as tabelas existem e a validação de esquema do Hibernate (`ddl-auto=validate`) passa. (RF-01, RF-09)
  - **Verificar:** `./mvnw spring-boot:run` sem erros de validação

- [x] **T1.3: `requestId`, MDC e formato dos logs**
  - **O que:**
    - Um filtro que lê o `X-Request-ID` (se for válido) ou gera um UUID, coloca no MDC, devolve no header da resposta e limpa o MDC no `finally`.
    - Logs em texto com `requestId` no `dev`; JSON estruturado fora do `dev`.
  - **Arquivos:** `shared/logging/RequestIdFilter.java`, `application.yaml`, `application-dev.yaml`
  - **Conceito:** filtros de servlet e a ordem entre eles; MDC; correlation id; logs estruturados.
  - **Aceite:** toda linha de log de uma requisição traz o `requestId`; o header de resposta `X-Request-ID` está presente; um `X-Request-ID` recebido e válido é reaproveitado.
  - **Verificar:** `curl -i -H 'X-Request-ID: teste-123' localhost:8080/database-test` e conferir o log

- [x] **T1.4: Erros padronizados com `ProblemDetail`**
  - **O que:**
    - Uma exceção base `ApiException` (com status e `code`) e um `@RestControllerAdvice` que devolve `ProblemDetail` com `code` e `requestId`.
    - Tratar erros de validação (Bean Validation) com a lista de campos.
    - Um erro inesperado vira `500`, sem stack trace na resposta, mas com log completo.
    - Resolver o TODO de erros do `ParkingController`.
  - **Arquivos:** `shared/error/ApiException.java`, `shared/error/GlobalExceptionHandler.java`, `parking/ParkingController.java`
  - **Conceito:** RFC 9457; `@RestControllerAdvice`; por que não vazar stack trace. (ADR 0005)
  - **Aceite:** um `POST /parking/checkin` com o corpo inválido responde `400` em `ProblemDetail` com os campos e o `requestId`.
  - **Verificar:** `curl -i -X POST localhost:8080/parking/checkin -H 'Content-Type: application/json' -d '{}'`

## Fase 2: Provisionamento
Ao fim desta fase: `POST /platform/tenants` cria uma **Empresa** de ponta a ponta (usuário, banco, permissões e migrations), e as **Empresas** de demonstração nascem sozinhas no perfil `dev`.

- [x] **T2.1: Criptografia das senhas (AES-GCM)**
  - **O que:** a classe `CredentialCipher` usa AES-256-GCM com a chave de `TENANT_CREDENTIALS_KEY` e um *nonce* aleatório de 12 bytes por operação, gravado junto com o texto cifrado. A API não sobe se a chave estiver ausente ou com tamanho inválido.
  - **Arquivos:** `tenancy/crypto/CredentialCipher.java`, `src/test/.../CredentialCipherTest.java`
  - **Conceito:** criptografia simétrica autenticada; *nonce*; por que nunca reutilizá-lo; *fail fast* na configuração. (ADR 0004)
  - **Aceite:** testes unitários cobrindo: criptografar e descriptografar devolve o original; dois resultados da mesma senha são diferentes; um texto cifrado adulterado é rejeitado.
  - **Verificar:** `./mvnw test -Dtest=CredentialCipherTest`

- [x] **T2.2: Regras de cadastro da Empresa**
  - **O que:**
    - O DTO `CreateTenantRequest` (`name`, `slug`, `cnpj`) e as validações:
      - slug: `^[a-z0-9]+(-[a-z0-9]+)*$`, com tamanho que garanta o nome do banco dentro do limite;
      - CNPJ: anotação `@Cnpj` que valida o dígito verificador nos formatos numérico **e alfanumérico** (RN-11). **Contrato estrito** (decidido pelo Gustavo na implementação): a entrada já vem no formato canônico (sem pontuação, letras maiúsculas); máscara ou minúsculas respondem `400`, sem normalização.
    - A derivação dos nomes `parking_<slug>` e `parking_<slug>_user`, validados por `^parking_[a-z0-9_]{1,50}$`.
    - ~~Slug ou CNPJ duplicado responde `409 TENANT_ALREADY_EXISTS`.~~ **Movido para a T2.5**, onde existem o serviço e o banco para testá-lo.
    - Não existe operação que altere o slug (já garantido na T1.2: sem setter e `updatable = false`).
  - **Arquivos:** `platform/dto/CreateTenantRequest.java`, `shared/validation/Cnpj.java`, `shared/validation/CnpjValidator.java`, `tenancy/TenantDatabaseNames.java`, testes unitários
  - **Conceito:** Bean Validation customizada; validação em lista permitida (*allowlist*) contra SQL injection. (ADR 0003)
  - **Aceite:** testes unitários com CNPJs válidos e inválidos (numéricos e alfanuméricos, conferidos no simulador da Receita), slugs válidos e inválidos (maiúsculas, acento, `;`, tamanho) e nomes derivados. (RN-11, RN-12)
  - **Verificar:** `./mvnw test`

- [x] **T2.3: Migration inicial do banco da Empresa**
  - **O que:** `db/migration/tenant/V1__tenant_metadata.sql` cria uma tabela técnica `tenant_metadata` (slug e data de provisionamento), preenchida no provisionamento **pelo provisionador, com o slug como parâmetro `?`** (decidido na implementação: a migration só cria a estrutura; nada de placeholders do Flyway). Ela permite que cada banco "diga de quem é": prova o roteamento e serve à verificação de integridade da T3.3 (P2).
  - **Arquivos:** `db/migration/tenant/V1__tenant_metadata.sql`
  - **Conceito:** um conjunto de migrations separado para N bancos.
  - **Aceite:** o script é aplicável a um banco vazio. (RF-04)
  - **Verificar:** coberto pela T2.4

- [x] **T2.4: Provisionador de banco (PostgreSQL)**, dividida em três partes (P6), cada uma com verificação e commit próprios:
  - [x] **T2.4a:** conexão do `parking_provisioner` (sem pool, fora da injeção padrão) e gerador de senhas.
  - [x] **T2.4b:** passos 1 a 4 (login, papel, banco, `REVOKE`/`GRANT CONNECT`), idempotentes.
  - [x] **T2.4c:** passo 5 (Flyway como o dono do banco), gravação da `tenant_metadata` e aceite completo.
  - **O que:** a classe `TenantDatabaseProvisioner` usa a conexão do `parking_provisioner` (só para isto) e executa passos idempotentes, cada um consultando o catálogo antes de agir:
    1. `pg_roles`: cria o `parking_<slug>_user` com uma senha forte gerada e `CONNECTION LIMIT 10` (P1); se ele já existir, redefine a senha. A senha vai ao servidor só em hash SCRAM-SHA-256 (`PGConnection.alterUserPassword`, decisão da T2.4b).
    2. `GRANT parking_<slug>_user TO parking_provisioner WITH SET TRUE, INHERIT FALSE`: o `SET TRUE` é necessário para criar um banco cujo dono é outro usuário (documentação do PostgreSQL 17); o `INHERIT FALSE` impede o provisionador de entrar nos bancos das Empresas (decisão da T2.4b).
    3. `pg_database`: cria o `parking_<slug>` com `OWNER parking_<slug>_user`, fora de transação. Se ele já existir com outro dono, falha.
    4. Com `SET ROLE parking_<slug>_user`: `REVOKE ALL ON DATABASE ... FROM PUBLIC` e `GRANT CONNECT ... TO parking_<slug>_user`. Depois, confere no catálogo que `PUBLIC` não tem nenhum privilégio (sem herança, um `REVOKE` sem o `SET ROLE` falha em silêncio).
    5. Flyway (`db/migration/tenant`) conectado como o usuário da **Empresa**.

    Todo nome é validado antes de ser concatenado, e nenhuma senha aparece em log.
  - **Arquivos:** `tenancy/provisioning/TenantDatabaseProvisioner.java`, `tenancy/provisioning/ProvisionerDataSourceConfig.java`, `tenancy/provisioning/ProvisioningProperties.java`, `tenancy/provisioning/PasswordGenerator.java`, `tenancy/provisioning/TenantProvisioningException.java`
  - **Conceito:** DDL fora de transação; idempotência; `SET ROLE` e `ADMIN OPTION` no PostgreSQL 16 ou superior; por que o Flyway roda como o dono do banco. (ADRs 0003 e 0004)
  - **Aceite:** depois de rodar duas vezes seguidas, o resultado é o mesmo, sem erro; o usuário de uma **Empresa** **não** consegue se conectar ao banco de outra. (RN-08, RN-06)
  - **Verificar:** feito antes da T2.5 com sondas temporárias; `psql -U parking_demo_a_user -d parking_demo_b` precisa falhar com `permission denied`

- [x] **T2.5: Serviço e endpoints de provisionamento**, dividida em três partes (P6):
  - [x] **T2.5a:** filtro da chave da plataforma (`401 PLATFORM_KEY_INVALID`).
  - [x] **T2.5b:** `POST /platform/tenants` (serviço com estado, senha criptografada, auditoria, `409`).
  - [x] **T2.5c:** `GET /platform/tenants` (paginado, com filtro por status) e `GET /platform/tenants/{id}` (com o histórico).
  - **O que:**
    - Um filtro da chave da plataforma (`X-Platform-Key`) em `/platform/**`, com comparação em tempo constante. Chave ausente ou inválida responde `401 PLATFORM_KEY_INVALID` (P4).
    - `POST /platform/tenants`: grava a **Empresa** como `PROVISIONING` com histórico; provisiona; grava `ACTIVE` ou `FAILED`, com histórico e log de auditoria. Responde `201` sem nenhuma credencial.
    - Slug ou CNPJ duplicado responde `409 TENANT_ALREADY_EXISTS` (vindo da T2.2): checagem antes de salvar **e** conversão da violação das constraints `uk_tenant_slug`/`uk_tenant_cnpj` (a *race condition* entre duas requisições simultâneas).
    - `GET /platform/tenants` paginado (`page`, `size`, `sort` com allowlist, filtro `status`) e `GET /platform/tenants/{id}` com o histórico de status (`404 TENANT_NOT_FOUND`).
    - Os endpoints da plataforma só tocam o autenticador.
  - **Arquivos:** `shared/security/PlatformKeyFilter.java`, `platform/TenantProvisioningService.java`, `platform/PlatformTenantController.java`, `platform/dto/TenantResponse.java`, `platform/TenantQueryService.java`, `platform/dto/TenantDetailResponse.java`
  - **Conceito:** orquestração de passos com estado; por que gravar `PROVISIONING` antes de começar; comparação em tempo constante (*timing attack*); paginação por *offset* e `@EntityGraph` contra a `LazyInitializationException`.
  - **Aceite:** sem a chave, a requisição é recusada; com a chave, a **Empresa** é criada como `ACTIVE` e o banco existe com a `tenant_metadata` preenchida; uma falha no meio deixa a **Empresa** `FAILED` com o motivo no histórico. (RF-01, RF-05, RF-07, RF-09, RN-04, RN-05, RN-06)
  - **Verificar:** `curl -i -X POST localhost:8080/platform/tenants -H "X-Platform-Key: $PLATFORM_KEY" -H 'Content-Type: application/json' -d '{"name":"Estacionamento Centro","slug":"centro","cnpj":"..."}'`

- [x] **T2.6: Reprocessamento**
  - **O que:** `POST /platform/tenants/{id}/reprocess` faz `FAILED → PROVISIONING` e executa o provisionamento de novo, aproveitando os passos idempotentes da T2.4. Fora de `FAILED`, responde `409`. Também aceita uma **Empresa** em `PROVISIONING` parada há mais que `myparking.provisioning.stale-after` (padrão 10 min, mínimo 5): grava `PROVISIONING → FAILED` ("interrompido") e `FAILED → PROVISIONING` e reprocessa (revisão da T2.6, escolha A).
  - **Arquivos:** `platform/TenantProvisioningService.java`, `platform/PlatformTenantController.java`, `platform/TenantStatusConflictException.java`, `platform/TenantNotFoundException.java`, `shared/error/ConflictException.java`, `tenancy/provisioning/ProvisioningProperties.java`
  - **Conceito:** idempotência na prática: retomar de onde parou; travamento otimista entre transações; limites de tempo (`socketTimeout`) como pré-requisito de qualquer "interrompido".
  - **Aceite:** uma **Empresa** que falhou (simulada, por exemplo, com o servidor das **Empresas** parado) termina `ACTIVE` depois de reprocessada. (RF-06, ADR 0006)
  - **Verificar:** parar o `postgres-tenants`, criar uma **Empresa** (fica `FAILED`), subir o servidor, chamar o `reprocess`

- [x] **T2.7: Empresas de demonstração (perfil `dev`)**
  - **O que:** um `ApplicationRunner` com `@Profile("dev")` provisiona `demo-a` e `demo-b`, só se elas ainda não existirem, chamando o mesmo serviço da T2.5.
  - **Arquivos:** `platform/dev/DemoTenantsInitializer.java`
  - **Conceito:** inicialização condicionada a perfil; reaproveitar o fluxo oficial em vez de criar um atalho.
  - **Aceite:** depois de um `docker compose down -v` e de subir a API, `demo-a` e `demo-b` existem e estão `ACTIVE`; ao reiniciar a API, nada é duplicado. (RF-10)
  - **Verificar:** `curl -H "X-Platform-Key: $PLATFORM_KEY" localhost:8080/platform/tenants`

## Fase 3: Roteamento
Ao fim desta fase: uma requisição com `X-Tenant-ID: demo-a` lê o banco da `demo-a`, e qualquer situação irregular devolve o erro definido no ADR 0005.

- [x] **T3.1: Contexto da Empresa e filtro**
  - **O que:**
    - `TenantContext` (um `ThreadLocal`) e uma interface `TenantResolver`. A implementação do perfil `dev` lê o `X-Tenant-ID`; no próximo ciclo, ela é trocada pela do JWT.
    - O `TenantFilter` roda depois do filtro do `requestId`: define o contexto e o MDC (`tenant`) e limpa os dois no `finally`.
    - As rotas `/platform/**` e `/actuator/**` não exigem **Empresa**; as demais exigem, e sem ela respondem `400 TENANT_REQUIRED`. (O `/actuator/**` saiu na T5.1, junto com o health check.)
  - **Arquivos:** `tenancy/TenantContext.java`, `tenancy/TenantResolver.java`, `tenancy/HeaderTenantResolver.java`, `tenancy/NoTenantResolver.java`, `tenancy/TenantFilter.java`, `tenancy/TenantDatabaseNames.java`, `shared/logging/RequestIdFilter.java`, `application-dev.yaml`
  - **Conceito:** `ThreadLocal` e o vazamento entre requisições; por que limpar no `finally`; inversão de dependência (o resolver pode ser trocado).
  - **Aceite:** sem o header, uma rota de **Empresa** responde `400`; o log mostra `tenant=demo-a` quando o header é enviado. (RF-02, RF-07, RN-01)
  - **Verificar:** `curl -i localhost:8080/tenant/info` (sem header)

- [x] **T3.2: Consulta da Empresa (sem cache, revisão da D10)**
  - **O que:** `TenantRegistry` consulta o autenticador a cada requisição, **sem cache** (o Gustavo reverteu a D10 na T3.2: a suspensão vale na hora, em todas as instâncias), buscando só id, slug e status (projeção). O filtro consulta o registro:
    - inexistente: `403` genérico;
    - `SUSPENDED`: `403 TENANT_SUSPENDED`;
    - `PROVISIONING` ou `FAILED`: `503 TENANT_UNAVAILABLE` (P3).
  - **Arquivos:** `tenancy/TenantRegistry.java`, `tenancy/TenantFilter.java`, `platform/TenantStatusView.java`, `platform/TenantRepository.java`
  - **Conceito:** consulta por requisição × cache (consistência imediata contra custo); projeção por classe no Spring Data; `403` em vez de `404`. (ADR 0005)
  - **Aceite:** cada situação devolve o status e o código definidos no ADR 0005; uma mudança de status no cadastro vale na requisição seguinte. (RN-02, RN-03, RN-09)
  - **Verificar:** `curl -i -H 'X-Tenant-ID: nao-existe' localhost:8080/tenant/info`

- [x] **T3.3: Roteamento de DataSource e pools sob demanda**, dividida em duas partes (P6):
  - [x] **T3.3a:** caminho feliz: roteador, pools sob demanda, unidade de persistência das **Empresas** e `GET /tenant/info`.
  - [x] **T3.3b:** falhas: banco da **Empresa** fora do ar = `503`; verificação de integridade (P2).
  - **O que:**
    - `TenantRoutingDataSource` (um `AbstractRoutingDataSource`) **sem** `defaultTargetDataSource`. Ele sobrescreve `determineTargetDataSource` para criar, sob demanda, um pool Hikari por **Empresa**: `computeIfAbsent`, pool pequeno, mínimo de 0 conexões ociosas, nome `tenant-<slug>`, senha descriptografada.
    - Uma segunda unidade de persistência (pacote `tenant`) aponta para o roteador.
    - A entidade `TenantMetadata` e o endpoint `GET /tenant/info`, que devolve o slug gravado **no banco da Empresa**.
    - Uma falha de conexão vira `503 TENANT_UNAVAILABLE`.
    - **Verificação de integridade (P2):** ao criar o pool, a API lê a `tenant_metadata` e confere se o slug bate com o cadastro. Se não bater, a **Empresa** fica indisponível (`503`) e é gerado um log de alerta.
  - **Arquivos:** `tenancy/routing/TenantRoutingDataSource.java`, `tenancy/routing/TenantDataSourceFactory.java`, `shared/config/TenantDataSourceConfig.java`, `tenant/TenantMetadata.java`, `tenant/TenantMetadataRepository.java`, `tenant/TenantInfoController.java`, `platform/TenantConnectionView.java`, `tenancy/TenantRegistry.java`
  - **Conceito:** padrão Proxy; o momento em que o Hibernate pede a conexão; concorrência com `ConcurrentHashMap.computeIfAbsent`; duas unidades de persistência. (ADR 0002)
  - **Aceite:** `X-Tenant-ID: demo-a` devolve `demo-a` e `X-Tenant-ID: demo-b` devolve `demo-b`; o pool só é criado no primeiro acesso, o que aparece no log; se o `db_name` da `demo-a` for alterado de propósito no cadastro para `parking_demo_b`, a resposta é `503`, e não os dados da `demo-b`. (RF-03, RN-08)
  - **Verificar:** `curl -H 'X-Tenant-ID: demo-a' localhost:8080/tenant/info` e o mesmo com `demo-b`

- [x] **T3.4: Migrations de todas as Empresas na inicialização**
  - **O que:** ao subir, a API aplica o Flyway (`db/migration/tenant`) em toda **Empresa** `ACTIVE`, uma de cada vez. Uma falha marca a **Empresa** como indisponível **só em memória** (o roteamento passa a responder `503 TENANT_UNAVAILABLE`), registra o erro e segue para a próxima. Ao fim, um log de resumo (quantas migradas, quantas falharam, versão).
  - **Arquivos:** `tenancy/migration/TenantMigrationRunner.java`, `tenancy/migration/TenantMigrator.java`, `tenancy/TenantAvailability.java` (criado na T3.3b)
  - **Conceito:** a mesma migration em N bancos; *advisory lock* do Flyway; isolar falhas. (D8, ADR 0006)
  - **Aceite:** com uma `V2` de teste, as duas **Empresas** de demonstração são migradas; uma **Empresa** com o banco quebrado não impede a outra e responde `503`. (RF-04)
  - **Verificar:** criar uma `V2` temporária, reiniciar a API, conferir a `flyway_schema_history` nos dois bancos e depois remover a `V2`

## Fase 4: Ciclo de vida
Ao fim desta fase: o **Admin da plataforma** suspende e reativa **Empresas**, com efeito imediato na instância e histórico completo.

- [x] **T4.1: Suspender e reativar**
  - **O que:**
    - As regras de transição ficam na própria entidade `Tenant` (`suspend(reason)`, `reactivate()`), seguindo o diagrama do ADR 0006, inclusive `FAILED → SUSPENDED`. Uma transição inválida responde `409 TENANT_STATUS_CONFLICT`.
    - `POST /platform/tenants/{id}/suspend` (motivo obrigatório) e `POST /platform/tenants/{id}/reactivate`.
    - Cada mudança grava o histórico e um log de auditoria.
    - Na suspensão, o pool **não** é fechado (decisão b da T4.1): o filtro já barra a próxima requisição, e o Hikari fecha as conexões paradas em 2 minutos.
    - Uma **Empresa** suspensa depois de falhar (`FAILED → SUSPENDED`) nunca teve banco pronto e não pode ser reativada (`409`; decisão a da T4.1, complemento do ADR 0006).
    - Um conflito de `@Version` responde `409`.
  - **Arquivos:** `platform/Tenant.java`, `platform/TenantLifecycleService.java`, `platform/TenantAudit.java`, `platform/PlatformTenantController.java`, `platform/dto/SuspendTenantRequest.java`, `platform/dto/ReactivateTenantRequest.java`
  - **Conceito:** regras de domínio dentro da entidade (modelo rico); travamento otimista na prática; por que não é preciso fechar o pool de uma **Empresa** suspensa.
  - **Aceite:**
    - Depois de suspensa, a **Empresa** responde `403 TENANT_SUSPENDED` na hora; reativada, volta a ler os mesmos dados.
    - Suspender sem motivo responde `400`; suspender uma **Empresa** `PROVISIONING` responde `409`.
    - Um teste com versão desatualizada recebe `409`.

    (RF-06, RF-09, RN-02, RN-07, RN-09, RN-10, RN-13)
  - **Verificar:** sequência de `curl` (suspender, `tenant/info`, reativar, `tenant/info`) e `./mvnw test`

## Fase 5: Limpeza
Ao fim desta fase: não sobra rota de teste, e uma queda do autenticador não pendura as requisições por 30 s.

> **Retirado pelo Gustavo (2026-12-09):** o health check (liveness e readiness, RF-08) é infraestrutura e não tem quem o use num projeto sem implantação. A T5.1 original deu lugar a esta limpeza.

- [x] **T5.1: Limpeza (no lugar do health check)**
  - **O que:**
    - Remover o `DatabaseController` (`/database-test`), um `SELECT 1` no autenticador que sobrou da Fase 1.
    - Tirar `/actuator` das rotas sem **Empresa** no `TenantFilter` (o Actuator não será adicionado).
    - Baixar a espera por conexão do pool do autenticador de 30 s (padrão do Hikari) para 5 s, o mesmo valor dos pools das **Empresas**.
  - **Arquivos:** remover `controller/DatabaseController.java`; `tenancy/TenantFilter.java`; `application.yaml`
  - **Aceite:** `/database-test` responde `404`; com o `postgres-auth` parado, a requisição falha em cerca de 5 s.
  - **Verificar:** `curl` com o `postgres-auth` parado, medindo o tempo

## Fase 6: Prova de isolamento
Ao fim desta fase: um teste automatizado prova, a cada build, que uma **Empresa** não enxerga outra.

- [x] **T6.1: Teste de isolamento com Testcontainers**
  - **O que:** um teste de integração sobe o PostgreSQL com Testcontainers, provisiona duas **Empresas** pelo serviço real e verifica:
    1. Uma requisição com `demo-a` lê `demo-a`, e com `demo-b` lê `demo-b`.
    2. Uma requisição sem header logo depois de uma com `demo-a`, na mesma thread, responde `400` e não reaproveita a **Empresa** anterior.
    3. O usuário da A não se conecta ao banco da B.
    4. Os endpoints da plataforma não devolvem dados operacionais.
  - **Arquivos:** `pom.xml` (Testcontainers e Failsafe), `src/test/.../TenantIsolationIT.java`, `src/test/resources/application-test.yaml`, `tenancy/HeaderTenantResolver.java` e `tenancy/NoTenantResolver.java` (perfil `test`); `ApiApplicationTests.java` removido
  - **Conceito:** testes de integração com infraestrutura real; o que um teste de isolamento precisa provar.
  - **Aceite:** o teste passa; quebrar de propósito a limpeza do `TenantContext` faz o teste falhar. (RN-05, RN-08)
  - **Verificar:** `./mvnw verify`

## Rastreabilidade

| Requisito | Tarefas |
|---|---|
| RF-01 | T1.2, T2.5 |
| RF-02 | T3.1 |
| RF-03 | T3.3 |
| RF-04 | T1.1, T2.3, T2.4, T3.4 |
| RF-05 | T2.4, T2.5 |
| RF-06 | T2.6, T4.1 |
| RF-07 | T2.5, T3.1 |
| RF-08 | ~~T5.1~~ retirado pelo Gustavo (infraestrutura) |
| RF-09 | T1.2, T2.5, T4.1 |
| RF-10 | T2.7 |
| RN-01 | T3.1 |
| RN-02 | T3.2, T4.1 |
| RN-03 | T3.2 |
| RN-04 | T2.5 |
| RN-05 | T2.5, T6.1 |
| RN-06 | T2.4, T2.5 |
| RN-07 | T4.1 |
| RN-08 | T2.4, T3.3, T6.1 |
| RN-09 | T3.2, T4.1 |
| RN-10 | T4.1 |
| RN-11 | T2.2 |
| RN-12 | T2.2 |
| RN-13 | T4.1 |

| Requisito não funcional | Tarefas |
|---|---|
| Menor privilégio (ADR 0004) | T0.1, T0.2, T2.4 |
| Senhas criptografadas e fora dos logs | T2.1, T2.4, T2.5 |
| Validação contra SQL injection (ADR 0003) | T2.2, T2.4 |
| Sem fallback / fail closed (ADR 0002) | T3.1, T3.3 |
| `requestId` e MDC | T1.3, T3.1 |
| Auditoria de status | T2.5, T4.1 |
| Status consultado a cada requisição (cache retirado) | T3.2 |
| Pools pequenos e nomeados | T3.3 |

## Registro de implementação
(preenchido por /implementar: data, tarefa, resumo, commit)

- **2026-12-04, T0.1:** `parking_auth_app` (dono do `autenticador`) e `parking_provisioner` (`CREATEDB CREATEROLE`) criados por scripts `.sh` de inicialização; senhas no `.env` com *fail fast* (`${VAR:?}`); bancos `tenant_demo_*` removidos. Desvios: script do `postgres-auth` em `.sh` (e não `.sql`) para ler a senha de variável de ambiente; `*.sh` forçado para LF no `.gitattributes`; o comando "Verificar" ganhou `-d postgres`. Commit: `53cbac7`.
- **2026-12-04, T0.2:** perfil `dev` ativado pelo `spring-boot-maven-plugin` (o `.jar` sobe sem perfil); o `application-dev.yaml` importa o `.env` (`optional:file:.env[.properties]`) como fonte única de senhas; a API conecta como `parking_auth_app` (confirmado na `pg_stat_activity`); `org.jetbrains:annotations` removida (não era usada); `ApiApplicationTests` com `@ActiveProfiles("dev")`. Desvio: chaves `TENANT_CREDENTIALS_KEY`/`PLATFORM_KEY` adiadas para T2.1/T2.5. Achado: placeholder sem valor não derruba o boot (o `Binder` o mantém literal, e o Hikari é lazy); decidido resolver na T1.1, com o Flyway conectando no boot. Commit: `a2b1815`.
- **2026-12-04, T1.1:** `spring-boot-starter-data-jpa`, `spring-boot-starter-flyway` e `flyway-database-postgresql` (versões do BOM do Boot 4.0.8: Hibernate 7.2.24, Flyway 11.14.1); `AuthDataSourceConfig` com `DataSource` (pool `auth`), `EntityManagerFactory` (unidade `auth`, pacote `platform`) e `JpaTransactionManager`, todos `@Primary`, configuração em `spring.datasource.*` e fábrica pelo `EntityManagerFactoryBuilder` (confirmado em execução: `hbm2ddl.auto=validate` e nomes em snake_case aplicados); `open-in-view: false`; Flyway em `db/migration/autenticador`. A `flyway_schema_history` é criada mesmo sem migrations (dona: `parking_auth_app`). *Fail fast* confirmado: com a senha errada ou ausente, a API não sobe. Compatibilidade: no Boot 4 o Flyway exige o starter (o `flyway-core` sozinho não ativa a autoconfiguração). Commit: `7f300b2`.
- **2026-12-04, T1.2:** `V1__tenant.sql` (`tenant` e `tenant_status_history`, com `UNIQUE` e `CHECK` de slug, CNPJ, status, porta e nomes `parking_*`, e índice na FK do histórico); entidades `Tenant` (raiz do agregado, UUID v7, `@Version`, slug e nomes do banco `updatable = false`) e `TenantStatusHistory` (`@Immutable`, criada só pelo `Tenant` via cascade); `TenantStatus` gravado como `STRING`; um único `TenantRepository`. Verificado: `validate` passa; UUID v7, `version=0` e histórico por cascade conferidos com um teste temporário; `CHECK`s conferidas no `psql`. Mudanças: **CNPJ alfanumérico** (RN-11 atualizada na análise e na T2.2) e `varchar(14)` em vez de `char(14)`. Commit: `b127c1f`.
- **2026-12-07, T1.3:** `RequestIdFilter` (`OncePerRequestFilter`, `HIGHEST_PRECEDENCE`): reaproveita o `X-Request-ID` se casar com `^[A-Za-z0-9._-]{1,64}$` (senão gera um UUID), coloca no MDC, devolve no header e limpa o MDC no `finally`; uma linha de access log por requisição (método, caminho, status, duração; sem headers, query string nem corpo). Logs em JSON **ECS** por padrão (`logging.structured.format.console: ecs`) e em texto no `dev`, com `logging.pattern.correlation`. Verificado: id válido reaproveitado, ausente ou inválido trocado por UUID, `404` também logado, JSON ECS com o campo `requestId` no `.jar` sem perfil. Commit: `fe8cfac`.
- **2026-12-07, T1.4:** `GlobalExceptionHandler` estende o `ResponseEntityExceptionHandler` (as exceções do Spring MVC também viram `ProblemDetail`) e centraliza tudo no `handleExceptionInternal`: todo erro tem `code` (os específicos `VALIDATION_ERROR`, `MALFORMED_REQUEST` e `INTERNAL_ERROR`; os demais derivados do status) e `requestId`; a validação traz `errors: [{field, message}]`. `ApiException` estende a `ErrorResponseException`. Política de log (decidida pelo Gustavo: os 4xx também são logados): `WARN` em uma linha para os erros conhecidos (validação só com os nomes dos campos) e `ERROR` com stack trace para o `500`; o stack trace nunca vai para a resposta. O `checkin` passa a responder `501` com o corpo válido. Verificado com 7 cenários (400, 400, 501, 405, 404, 415 e 500, este com um endpoint temporário já apagado). Fecha a limitação da T1.3 (exceções sem `requestId` no `/error`). Commit: `30f1d05`.
- **2026-12-07, T2.1:** `CredentialCipher` com AES-256-GCM; formato `[versão 1 byte][nonce 12][cifrado][tag 16]` (o byte de versão prepara a rotação de chave); o slug da Empresa entra como dado associado (AAD, com o prefixo `tenant-db-password:`), então uma senha copiada para a linha de outra Empresa não descriptografa; chave em Base64 (32 bytes) na `TENANT_CREDENTIALS_KEY`, validada na inicialização sem expor o valor. 9 testes unitários (ida e volta, nonce diferente, formato, adulteração, outra Empresa, outra chave, versão desconhecida, entrada truncada, chave inválida). Mudança: o `.env.example` traz a variável **vazia** (nenhuma chave entra no repositório) e cada pessoa gera a sua no `.env`. Achado: `@Value` falha com placeholder sem valor, ao contrário do Binder (T0.2). Commit: `486f1e6`.
- **2026-12-07, T2.2:** `CreateTenantRequest` (nome até 150; slug pela regex e até 45; `@Cnpj`); `@Cnpj`/`CnpjValidator` com o módulo 11 e o valor ASCII − 48 (numérico e alfanumérico), recusando sequências repetidas, com mensagens distintas para o formato e para o dígito; `TenantDatabaseNames` deriva `parking_<slug>` e `parking_<slug>_user` e confere `^parking_[a-z0-9_]{1,50}$` no construtor compacto (vale também para valores lidos do banco). 41 testes novos (algoritmo, DTO pelo Hibernate Validator sem Spring, nomes derivados); uma mutação proposital no algoritmo foi detectada por 4 testes. Mudanças: CNPJ com contrato estrito (sem normalização) e o `409` movido para a T2.5. Revisão pedida pelo Gustavo: o `@Cnpj` passou a recusar texto vazio e só com espaços (só `null` é aceito, convenção do Bean Validation), e o CNPJ e o slug usam `@NotNull` em vez de `@NotBlank`, então cada entrada vazia gera exatamente uma mensagem (antes, `"   "` gerava duas); testes novos para `null`, `""` e `"   "`, que falham com o desenho antigo. Os CNPJs de teste (o exemplo oficial da Receita `12ABC34501DE35` e os numéricos clássicos) foram conferidos pelo cálculo, não no simulador. Commit: `e9fb966`.
- **2026-12-08, T2.3:** `db/migration/tenant/V1__tenant_metadata.sql`: `tenant_metadata` com uma linha só (`id boolean PRIMARY KEY DEFAULT true CHECK (id)`), `tenant_slug` com a mesma `CHECK` do autenticador e `provisioned_at`. A migration cria só a estrutura; o provisionador (T2.4) grava o slug com `?`. Verificado num banco descartável no `postgres-tenants` (aplicada sem erro; recusa a 2ª linha, `id = false` e slug inválido), apagado em seguida. Demonstração para o Gustavo, que duvidou do `?` contra SQL injection: com concatenação, `x'); DROP TABLE vitima; --` apagou a tabela; com `PreparedStatement`, o valor foi gravado como texto, e o log do Postgres mostrou o comando (`VALUES ($1)`) e o valor (`Parameters: $1 = ...`) chegando separados. Commit: `8ea7109`.
- **2026-12-08, T2.4a:** `ProvisioningProperties` (`myparking.provisioning.*`, `@ConfigurationProperties` + `@Validated`, recusando valores com `${` sem abrir conexão); `ProvisionerDataSourceConfig` com `DriverManagerDataSource` (sem pool) e `@Bean(defaultCandidate = false)`; `PasswordGenerator` com `SecureRandom`, 32 caracteres `[A-Za-z0-9]` (~190 bits). Verificado: 5 testes unitários; uma sonda temporária (apagada) mostrou que o `DataSource` sem nome e o `JdbcTemplate` continuam no `parking_auth_app` e que só o `@Qualifier` recebe o `parking_provisioner`; 0 conexões ociosas do provisionador; com o `postgres-tenants` parado, a API sobe e o autenticador responde (ADR 0002); com a senha indefinida, o `.jar` não sobe (pelo Maven o teste era inválido, porque o Maven também interpreta `${...}`). Commit: `85e1068`.
- **2026-12-08, T2.4b:** `TenantDatabaseProvisioner` (passos 1 a 4) e `TenantProvisioningException`; o driver do PostgreSQL passou de `runtime` para `compile` (uso da `PGConnection`). Decisões tomadas a partir de experimentos no PostgreSQL 17: a senha vai só em hash (um `CREATE ROLE ... PASSWORD` que falha grava a senha em texto puro no log do servidor) e o provisionador não herda os logins das Empresas (com herança, ele entrava no banco da Empresa; o Gustavo cogitou manter a herança para "ver tudo", mas para isso já existe o `tenants_admin`, e a herança contradiria o ADR 0004). Verificado com uma sonda temporária (apagada) e duas Empresas de teste com senhas fictícias: duas rodadas sem erro; a senha nova entra e a velha é recusada; A no banco B, B no banco A e o provisionador no banco A recebem `permission denied`; com `log_statement = all`, zero ocorrências das senhas no log do servidor, só `PASSWORD 'SCRAM-SHA-256$...'`; nenhum WARNING; catálogo com `CONNECTION LIMIT 10`, `inherit=false set=true` e só o dono na ACL. Caminhos de defesa: um banco com o nome certo e outro dono é recusado, e a conferência de `PUBLIC` acha os privilégios padrão (`datacl` nulo); sem o `coalesce`/`acldefault`, não acharia. Tudo de teste apagado e `log_statement` restaurado. **Correção posterior:** eu tinha afirmado que, sem herança, a credencial do provisionador vazada "não lê os dados de nenhuma Empresa". Um teste mostrou que ela lê, escalando de propósito (`SET ROLE` para o dono + `GRANT CONNECT` a si mesma, ou `ALTER ROLE ... PASSWORD`, graças ao `ADMIN` automático do PostgreSQL 16+). O `INHERIT FALSE` impede o acesso por padrão (bug ou injeção no fluxo normal), não um atacante com a credencial; isso já constava no ADR 0004 ("o provisionador continua poderoso"). O comentário da classe foi corrigido. Commit: `f01b7e3`.
- **2026-12-08, T2.4c:** passo 5 (`Flyway.configure()` por código, conectado como o login da Empresa, em `classpath:db/migration/tenant`) e passo 6 (`INSERT ... ON CONFLICT (id) DO NOTHING` com `?`, depois confere o slug gravado; outro slug = falha). A assinatura passou a `provision(slug, senha)`: os nomes são derivados dentro, então o slug gravado sempre corresponde ao banco. Verificado com uma sonda temporária (apagada), duas Empresas e senhas fictícias: na 1ª rodada o Flyway aplicou a V1; na 2ª, "up to date", sem erro; `flyway_schema_history` com `installed_by` = login da Empresa; tabelas com a Empresa como dona; `tenant_metadata` com 1 linha e o slug certo; 0 conexões das Empresas abertas depois. Aceite do plano: `psql` de outro container como `parking_probe_a_user` no banco B recebe `permission denied`, e no banco A entra. Com o slug alterado na mão no banco A, o provisionamento recusa. Tudo de teste apagado. Commit: `5052b96`.
- **2026-12-08, T2.5a:** `shared/security/PlatformKeyFilter` (`OncePerRequestFilter`, ordem `HIGHEST_PRECEDENCE + 10`), escolha (a) do Gustavo entre filtro, interceptor e Spring Security. A recusa é entregue ao `HandlerExceptionResolver` do Spring MVC (um filtro roda antes dele, e o `@RestControllerAdvice` não veria a exceção), então o `401 PLATFORM_KEY_INVALID` sai no formato padrão, com `requestId` e a linha WARN do funil. Comparação em tempo constante: SHA-256 dos dois lados + `MessageDigest.isEqual`; o filtro guarda só o hash. Chave em `myparking.platform.key: ${PLATFORM_KEY}`, lida com `@Value` (falha no boot se faltar) e com mínimo de 32 caracteres; `.env.example` com `PLATFORM_KEY=` vazio. O caminho protegido vem do servlet path (decodificado e normalizado pelo Tomcat). Verificado: 5 testes unitários; com o `.jar` e uma chave fictícia por variável de ambiente, sem chave ou com chave errada = 401 no formato padrão, chave certa = 404 (ainda não há rota), `/database-test` sem chave = 200, a chave não aparece no log, boot sem a chave e com chave curta = API não sobe; `/%70latform`, `/platform;x=1`, `/x/../platform` e `//platform` sem chave = 401, e `/platform%2F...` = 400 (o Tomcat recusa). Mutação: com `getRequestURI()` no lugar do servlet path, os três primeiros truques passavam sem chave (404 em vez de 401). Commit: `9a7d86e`.
- **2026-12-08, T2.5b:** `TenantProvisioningService` com três etapas e duas transações (escolha 1a): tx1 grava `PROVISIONING` (com `saveAndFlush`) → provisionamento sem transação → tx2 relê e grava `ACTIVE` (senha criptografada) ou `FAILED` (motivo). Fronteiras com `TransactionTemplate` (escolha 2a, por causa do *self-invocation* do `@Transactional`). Falha responde `201` com `status: FAILED` (escolha 3a). `Tenant.activate`/`fail` com transição fechada; `TenantRepository.existsBySlug`/`existsByCnpj`; `TenantResponse` como lista explícita de campos, sem credenciais; `PlatformTenantController` (`POST`, `Location`). `409 TENANT_ALREADY_EXISTS` em duas camadas: checagem prévia e tradução de `uk_tenant_slug`/`uk_tenant_cnpj`; outra constraint continua `500`. Motivo no histórico: só a nossa mensagem e o tipo da causa raiz. Auditoria no logger `audit`, com campos estruturados. Verificado: 4 testes unitários de `Tenant`; com o `.jar`, sucesso = `201` + `Location` + `ACTIVE`; slug e CNPJ repetidos = `409` com a mensagem certa; validação = `400`; sem chave = `401`; 8 POSTs simultâneos com o mesmo slug = 1 × `201` e 7 × `409`, um deles barrado pela constraint (`uk_tenant_slug` no log do `postgres-auth`); uma sonda temporária (apagada) decifrou a senha do cadastro e conectou no banco da Empresa (`tenant_metadata` com o slug certo); senha cifrada com 61 bytes (1 + 12 + 32 + 16); com o `postgres-tenants` parado, `201` + `FAILED` e o histórico com "Falha ao provisionar o banco parking_t25b_falha (ConnectException)"; em ECS, os campos da auditoria viram campos do JSON, com o `requestId`; a chave da plataforma não aparece no log. Dados de teste apagados nos dois servidores. Commit: `c02a60d`.
- **2026-12-08, T2.5c:** `GET /platform/tenants` paginado (escolha do Gustavo), com filtro `?status=` (pedido dele), devolvendo `PagedModel` (formato estável `content` + `page`, em vez do `Page` serializado direto); padrão `size=20` e `sort=createdAt,desc`; teto `spring.data.web.pageable.max-page-size: 100` (acima dele o Spring reduz, sem erro); ordenação só por `name`, `slug`, `status`, `createdAt` e `updatedAt` (allowlist: sem ela, dava para ordenar pela senha cifrada, e um campo inexistente virava `500`), com o `id` sempre como desempate (ordem estável entre páginas). `GET /platform/tenants/{id}` com o histórico de status (`TenantDetailResponse`; o Gustavo deixou a escolha em aberto e ficou a recomendação), carregado com `@EntityGraph` num único `left join`; `404 TENANT_NOT_FOUND`. Leituras no `TenantQueryService` (`@Transactional(readOnly = true)` no gerenciador do autenticador). O `GlobalExceptionHandler` passou a tratar parâmetro com tipo errado (`?status=XYZ`, `{id}` que não é UUID) como `400 VALIDATION_ERROR` com o nome do parâmetro (e os valores aceitos, num enum), sem repetir o valor recebido. Verificado: 4 testes unitários (desempate, filtro, allowlist, `404`); com o `.jar` e 4 Empresas de teste (3 `ACTIVE`, 1 `FAILED` com o `postgres-tenants` parado): ordem padrão, `sort=name,asc&size=2` nas páginas 0 e 1, `status=FAILED`, `size=500` → `100`, detalhe com o motivo do `FAILED`, `404`, `400` para id e status inválidos, `400 INVALID_SORT` para `sort=encryptedDbPassword`, `401` sem chave. SQL conferido: o detalhe sai num `select ... left join tenant_status_history ... order by changed_at`; a lista faz a página (`order by ..., id fetch first ? rows only`) e o `count(*)`. Mutação: sem o `@EntityGraph`, o detalhe dá `500` (`LazyInitializationException`). Observações: a lista carrega a entidade inteira (inclusive a senha cifrada, que não sai na resposta), e uma projeção em DTO evitaria isso; uma Empresa presa em `PROVISIONING` (queda da API entre a tx1 e a tx2) não tem saída pela T2.6, que só aceita `FAILED`. Dados de teste apagados nos dois servidores. Commit: `1375d92`.
- **2026-12-08, T2.6:** `POST /platform/tenants/{id}/reprocess` (`200` com a **Empresa** como terminou, `ACTIVE` ou `FAILED`; `404`; `409 TENANT_STATUS_CONFLICT`). `Tenant.restartProvisioning()` (`FAILED → PROVISIONING`); as etapas 2 e 3 do cadastro viraram `provisionAndRecord`, comum ao cadastro e ao reprocessamento. Decisão 1c do Gustavo: na inicialização, o `InterruptedProvisioningRecovery` (`ApplicationRunner`) marca como `FAILED` as **Empresas** em `PROVISIONING` há mais que `stale-after`, só com transições do ADR 0006. Ele destacou que o intervalo é crucial, então entraram duas proteções: (1) `connectTimeout=10` e `socketTimeout=60` na URL do provisionador e do Flyway das **Empresas** (o padrão do driver é esperar para sempre) e um piso de 5 minutos no `stale-after` (a API não sobe com menos); (2) a tx2 só grava se a `version` ainda for a da tx1, senão descarta o resultado e responde `409` (sem isso, um provisionamento atrasado gravaria uma senha que o banco já não aceita). Decisão 2b: transição inválida lança `TenantStatusConflictException`, uma exceção de domínio sem HTTP (`shared/error/ConflictException`), traduzida em `409` pelo `GlobalExceptionHandler`; os testes da `Tenant` passaram de `IllegalStateException` para ela. Verificado: 76 testes (3 novos; eu tinha contado 77 porque sobrou em `target/` o relatório da sonda apagada da T2.5b); com o `.jar`: **Empresa** criada com o `postgres-tenants` parado (`FAILED`) e reprocessada = `ACTIVE`, histórico com 4 linhas, e uma sonda temporária (apagada) decifrou a senha nova e conectou no banco; reprocessar `ACTIVE` = `409`; id inexistente = `404`; 8 reprocessamentos simultâneos = 1 × `ACTIVE` e 7 × `409` (6 pela regra de transição, 1 pelo travamento otimista), com um único reprocessamento no histórico; com o servidor congelado (`docker pause`), o provisionamento desistiu em 65 s (`SocketTimeoutException`) e ficou `FAILED`; queda real da API no meio de dois provisionamentos: na volta, a que tinha `updated_at` de 1 hora atrás virou `FAILED` ("Provisionamento interrompido: sem resultado após 10 minutos...") e a recente ficou intocada (reprocessá-la = `409`); a interrompida, reprocessada, ficou `ACTIVE` e a sonda conectou. Conferência da `version`: com o provisionamento travado por um lock na `tenant_metadata` e a `version` alterada por fora (status ainda `PROVISIONING`), a tx2 descartou o resultado (`409`, `version` intocada). Mutação: sem a conferência, a tx2 gravou `ACTIVE` por cima. Dados de teste apagados nos dois servidores. **Limitação encontrada na correção da pergunta 3:** a recuperação só roda na inicialização; se a API cair e voltar em menos de `stale-after` (o comum com reinício automático), a **Empresa** fica em `PROVISIONING` até a próxima inicialização (decisão pendente, levada para a T2.7). Commit: `8be18b9`.
- **2026-12-09, T2.6 (revisão):** o Gustavo preferiu tirar a recuperação automática na inicialização: o admin vê as **Empresas** paradas na lista (`?status=PROVISIONING`) e decide. Escolha A entre duas formas: o próprio `reprocess` passa a aceitar `PROVISIONING` sem mudança há mais que `stale-after`, gravando `PROVISIONING → FAILED` ("Provisionamento interrompido...") e `FAILED → PROVISIONING` na mesma tx1 (só transições do ADR 0006; duas linhas de histórico e duas de auditoria). `PROVISIONING` recente = `409` com o instante a partir do qual dá para tentar. Saíram o `InterruptedProvisioningRecovery` e a consulta `findByStatusAndUpdatedAtBefore`; ficaram os timeouts, o piso do `stale-after` e a conferência da `version` na tx2. Registrado no ADR 0007. `@OrderBy("changedAt, id")` no histórico: duas mudanças na mesma transação podem empatar no `changed_at`, e o `id` (UUID v7) desempata. Verificado com uma queda real (servidor das **Empresas** congelado e a API derrubada no meio do cadastro): `reprocess` logo depois = `409` ("Tente de novo a partir de ..."); com o `updated_at` recuado 1 hora = `200 ACTIVE`, histórico na ordem `PROVISIONING`, `FAILED` (interrompido), `PROVISIONING`, `ACTIVE`, e a sonda conectou com a senha nova. Commit: `08e9ced`.
- **2026-12-09, T2.7:** `platform/dev/DemoTenantsInitializer` (`ApplicationRunner` + `@Profile("dev")`) chama o `TenantProvisioningService.create` para `demo-a` e `demo-b` (nomes e CNPJs fictícios, com dígitos válidos) quando o slug não existe. Se a demo existe e não está `ACTIVE`, só avisa no log com o id para reprocessar (escolha do Gustavo: reprocessamento manual). Falhas não derrubam a API; um `409` de corrida é ignorado. `TenantRepository.findBySlug`. Verificado com o `.jar`, partindo dos dois servidores sem as demos: 1ª subida = as duas `ACTIVE` (auditoria `(nova) → PROVISIONING → ACTIVE`) e a sonda conectou nas duas; 2ª subida = nenhuma linha, `version` 1, total 2; sem o perfil `dev`, com a `demo-b` apagada = zero linhas do inicializador e nada recriado; com o `postgres-tenants` parado = `demo-b` `FAILED`; na subida seguinte, com o servidor de volta = aviso com o id e continua `FAILED`; reprocesso manual = `ACTIVE`, e a sonda conectou. **Achado:** o `ApiApplicationTests` sobe o contexto inteiro com `@ActiveProfiles("dev")` contra os bancos locais, então o `./mvnw test` também roda o inicializador e cria as demos de verdade; o Gustavo escolheu deixar assim até a T6.1 (Testcontainers). As demos ficam no ambiente local (é o estado esperado do `dev`); os dados de teste foram apagados. Commit: `8d3ec99`.
- **2026-12-09, T3.1:** `TenantContext` (`ThreadLocal<String>`; só o filtro escreve, `remove()` no `finally`), `TenantResolver` com `HeaderTenantResolver` (`X-Tenant-ID`, `@Profile("dev")`) e `NoTenantResolver` (`@Profile("!dev")`, nunca resolve: escolha 1b, "fechado por padrão" até o JWT), e `TenantFilter` (ordem `HIGHEST_PRECEDENCE + 20`, depois do `requestId` e da chave da plataforma). `/platform/**` e `/actuator/**` ficam de fora (pelo servlet path, como na T2.5a); sem **Empresa** = `400 TENANT_REQUIRED`; valor fora do formato de slug = `403` genérico "Acesso negado." (escolha 2a; `TenantDatabaseNames.isValidSlug`, que confere o tamanho antes da regex), e o valor nunca vai para o MDC nem para o log. O MDC `tenant` fica para o `RequestIdFilter`, que agora faz `MDC.clear()` no fim (escolha 3b: a linha de resumo da requisição também mostra a **Empresa**); padrão do log no `dev`: `[requestId] [tenant]`. Verificado: 84 testes (8 novos, incluindo o vazamento na mesma thread). Mutação: sem o `clear()` do `finally`, 4 testes falham, um deles porque herdou a **Empresa** do teste anterior na mesma thread. Com o `.jar`: sem header = `400 TENANT_REQUIRED` com `requestId`; `X-Tenant-ID: demo-a` passa e as duas linhas do log mostram `[demo-a]`; `Demo A` = `403`, sem o valor no log; `/platform/tenants` sem **Empresa** = `200`; `/database-test` passa a exigir **Empresa** (o plano já prevê removê-lo); 60 requisições simultâneas, alternando `demo-b` e sem **Empresa**, em 9 threads reaproveitadas: 0 vazamentos; sem o perfil `dev`, `X-Tenant-ID: demo-a` = `400 TENANT_REQUIRED`. A rota `/tenant/info` do "Verificar" só existe a partir da T3.3. Commit: `739b384`.
- **2026-12-09, T3.2:** o Gustavo tirou o cache ("não faz sentido agora"): revisão da D10 da análise para a opção A, anotada lá (a análise já dizia "sem ADR: é fácil de reverter"). `TenantRegistry.find(slug)` usa `TenantRepository.findStatusViewBySlug`, uma projeção por classe (`TenantStatusView`: id, slug, status), e o SQL confirmado é `select t1_0.id,t1_0.slug,t1_0.status from tenant t1_0 where t1_0.slug=?`, sem a senha cifrada. O `TenantFilter` consulta o registro depois de validar o formato: inexistente = o mesmo `403` "Acesso negado." do formato inválido (RN-03); `SUSPENDED` = `403 TENANT_SUSPENDED`; `PROVISIONING`/`FAILED` = `503 TENANT_UNAVAILABLE`; só `ACTIVE` segue (RN-09). O MDC recebe o slug logo depois da validação do formato, então as recusas também saem no log com a **Empresa**. Uma falha na consulta (autenticador fora do ar) vai para o `HandlerExceptionResolver` e vira `500 INTERNAL_ERROR` no formato padrão. O mapa de pools da T3.3 continua: não é cache de status. Verificado: 89 testes (5 novos no `TenantFilterTest`, que agora usa o registro simulado com Mockito, incluindo "formato inválido nem chega ao banco"); com o `.jar`: `demo-a` passa; `nao-existe` = `403` genérico; `demo-b` suspensa por SQL = `403 TENANT_SUSPENDED` já na requisição seguinte, e de volta a `ACTIVE` passa na seguinte; uma **Empresa** `FAILED` = `503`, com `[t32-falha]` no log; com o `postgres-auth` parado = `500 INTERNAL_ERROR` com `requestId` e `[demo-a]` no log, depois de **30 s** (o `connectionTimeout` padrão do Hikari; a readiness da T5.1 tira a instância do ar nesse caso). Dados de teste apagados. Commit: `db2e048`.
- **2026-12-09, T3.3a:** `TenantRoutingDataSource` (`AbstractRoutingDataSource` sem `defaultTargetDataSource`; sem **Empresa** no contexto = `IllegalStateException`, ADR 0002) com os pools num `ConcurrentHashMap` e criação dentro do `computeIfAbsent` (escolha a); fecha todos os pools no `destroy()`. `TenantDataSourceFactory`: Hikari `tenant-<slug>`, máximo 5, mínimo 0, conexão parada fechada em **2 minutos** (o Gustavo trocou os 5 propostos), espera de 5 s; senha decifrada só ali; dados de conexão pela projeção `TenantConnectionView`, lida uma vez por **Empresa**. `TenantDataSourceConfig`: unidade `tenant` (pacote `tenant`), roteador com `@Bean(defaultCandidate = false)`, `tenantTransactionManager`, e `hibernate.boot.allow_jdbc_metadata_access=false` + dialeto explícito + `hbm2ddl.auto=none`, para o Hibernate não pedir conexão ao subir (não há **Empresa** na inicialização). `TenantMetadata` (`@Immutable`), `TenantMetadataRepository` e `GET /tenant/info`. Verificado: 93 testes (4 novos no `TenantRoutingDataSourceTest`: sem **Empresa** não há banco padrão; cada **Empresa** no seu pool, reaproveitado; 20 threads simultâneas = 1 pool; criação que falha não fica guardada). Mutação: trocando o `computeIfAbsent` por `get` + `put`, as 20 threads criaram 20 pools. Com o `.jar`: o `ApiApplicationTests` e a subida não abriram nenhuma conexão com o servidor das **Empresas** (0 pools até o primeiro acesso); `X-Tenant-ID: demo-a` = `{"tenantSlug":"demo-a"}` e `demo-b` = `demo-b`, lidos na `tenant_metadata` de cada banco; 20 requisições simultâneas = 1 pool por **Empresa** (com `[requestId] [demo-a]` no log de criação); no `pg_stat_activity`, `parking_demo_a_user` em `parking_demo_a` e `parking_demo_b_user` em `parking_demo_b`; sem header = `400`; depois de 143 s parados, 0 conexões da API no servidor, e a requisição seguinte reaproveitou o pool. Commit: `4f5345b`.
- **2026-12-09, T3.3b:** falhas do roteamento. `UnavailableException` (em `shared/error`, sem HTTP, como a `ConflictException`) e `TenantUnavailableException` (`503 TENANT_UNAVAILABLE`). O roteador converte em `TenantUnavailableException` a falha ao criar o pool e a `SQLException` do `getConnection()` com o pool já criado; sem **Empresa** no contexto continua `IllegalStateException` (500, erro de programação). O `GlobalExceptionHandler` procura a `UnavailableException` na cadeia de causas (o Spring a entrega dentro de uma `CannotCreateTransactionException`) e loga o `503` como `WARN` com a causa raiz, sem *stack trace*. **Decisão (a):** sem disjuntor, toda requisição tenta de novo, e a **Empresa** volta assim que o banco volta; o disjuntor (*circuit breaker*, ex.: Resilience4j) fica como evolução, contra o vizinho barulhento. Verificação de integridade (P2) na `TenantDataSourceFactory`, antes de entregar o pool: lê a `tenant_metadata`; se não bater (ou não houver linha), fecha o pool, loga `ERROR` "INTEGRIDADE" e marca a **Empresa** como indisponível em memória (`TenantAvailability`, ADR 0006) até a próxima inicialização; uma falha na consulta só dá `503`, sem marcar. O `TenantFilter` responde `503` para uma **Empresa** marcada, sem tocar no banco dela. Verificado: 101 testes (novos: 4 de integridade, 2 do handler, 1 do filtro, 1 do roteador). Mutação: desligando a comparação, 2 testes de integridade falharam. Com o `.jar`: banco das **Empresas** parado = `503` em 1 s sem pool e em 5 s com pool (a espera do Hikari), sem *stack trace*, com a causa no log; banco de volta = `200` na requisição seguinte. `tenant_metadata` do `parking_demo_a` alterada para "demo-b" = `503` + `ERROR` de integridade, 0 conexões da API ficaram no `parking_demo_a`, `demo-b` seguiu `200`; corrigido o banco, `demo-a` seguiu `503` até reiniciar, e depois `200`. Cadastro da `demo-a` apontando para `parking_demo_b` = `503` já no login (`permission denied for database "parking_demo_b"`: o `REVOKE CONNECT` da T2.4 é a primeira barreira; a integridade é a segunda). Dados restaurados. Commit: `0a7bb2c`.
- **2026-12-09, T3.4:** `TenantMigrator` aplica o Flyway (`TenantMigrator.LOCATION`, a mesma pasta do provisionamento) no banco de uma **Empresa**, conectado como o login dela, com `connectTimeout=10` e sem `socketTimeout` (uma migration longa não pode ser cortada). `TenantMigrationRunner` (`ApplicationRunner`) percorre as **Empresas** `ACTIVE` em ordem de slug (projeção `TenantConnectionView`, agora com `jdbcUrl()`, que o pool também usa), uma de cada vez, com a **Empresa** no MDC; a falha marca a **Empresa** como indisponível (`TenantAvailability`), loga `ERROR` e segue; no fim, um resumo (`N ok, M falharam [slugs], versão [...]`). **Decisões do Gustavo:** (1) conexão direta, sem passar pela fábrica de pools nem pela verificação de integridade: a migration só mexe na estrutura, que é igual em todas as **Empresas**, e não serve dados (se um dia houver migration que grave dados de uma **Empresa**, revisitar); (2) depois que a API sobe (`ApplicationRunner`), aceitando a janela em que a porta já está aberta e as migrations ainda rodam (no log: Tomcat às 01:50:44.832, migrations a partir de 01:50:45.383); em produção, a *readiness probe* cobre a janela. Verificado: 103 testes (2 novos no `TenantMigrationRunnerTest`: a falha de uma **Empresa** não impede as outras e nada sobra no MDC). Mutação: capturando só `IllegalArgumentException`, a `FlywayException` da `demo-b` derrubou o laço. Com o `.jar`: só a V1 = "0 aplicadas, versão 1" nas duas; com uma `V2` temporária = "1 aplicada, versão 2" nas duas, `flyway_schema_history` com 1 e 2 e a tabela com o login da **Empresa** como dona; com uma `V3` que conflita só no `parking_demo_b` = `demo-a` na versão 3 e `200`, `demo-b` com `ERROR` (`relation "t34_conflict" already exists`) e `503`, e a V3 nem aparece no histórico da `demo-b` (DDL transacional do Postgres: a migration foi desfeita por inteiro). Temporários removidos (arquivos, tabelas e linhas do histórico); subida final = "2 ok, 0 falharam, versão [1]", as duas `200`. Também corrigido: a nota "Revisto na T3.2" da análise tinha sido colada por engano na D6, D8 e D14 (ficou só na D10); o ADR 0006 ganhou a nota "Refinado na T3.3b e na T3.4". Commit: `750d597`.
- **2026-12-09, T4.1:** `Tenant.suspend(reason)` (de `ACTIVE` ou `FAILED`; motivo em branco = `IllegalArgumentException`, última barreira da RN-13) e `Tenant.reactivate(reason)` (só de `SUSPENDED` e só se a **Empresa** tem senha, isto é, já foi provisionada); `requireStatus` passou a aceitar mais de um status de origem ("exige uma Empresa ACTIVE ou FAILED"). `TenantLifecycleService` com `TransactionTemplate`: lê, aplica a transição e grava; a `OptimisticLockingFailureException` sai no commit, dentro do `execute`, e vira `409` (RN-10); a auditoria vem depois do commit. `TenantAudit` extraído do provisionamento (logger `audit`; `SUSPENDED` em `WARN`; o motivo fica só no campo estruturado, nunca no texto da mensagem, contra *log injection*). `POST /platform/tenants/{id}/suspend` (`SuspendTenantRequest`: `@NotBlank`, até 500) e `POST /{id}/reactivate` (corpo opcional). **Decisões do Gustavo:** (1) **b**, não fechar o pool na suspensão; (2) **a**, uma **Empresa** que nunca funcionou não pode ser reativada ("por que eu reativaria algo que nunca funcionou?"); suspender serve para deixar de atender e guardar os dados. Verificado: 112 testes (5 novos no `TenantTest`, 4 no `TenantLifecycleServiceTest`, incluindo a versão desatualizada no commit = `409` e a transição inválida = *rollback*). Mutação: sem a checagem da senha, uma **Empresa** desistida voltava a `ACTIVE` (o teste pegou). Com o `.jar`, na `demo-b`: sem corpo = `400 MALFORMED_REQUEST`; motivo em branco = `400 VALIDATION_ERROR` "Motivo é obrigatório"; suspender = `200 SUSPENDED` e `/tenant/info` = `403 TENANT_SUSPENDED` na hora; suspender de novo = `409`; reativar sem corpo = `200 ACTIVE`, e `/tenant/info` = `200` com o mesmo `provisionedAt` (os mesmos dados, RN-07); reativar de novo = `409`; id inexistente = `404`. Corrida real no Postgres: um `psql` incrementou a `version` e segurou a transação por 4 s; a suspensão da API esperou a trava da linha e respondeu `409` "alterada por outra operação", sem deixar linha no histórico nem na auditoria. Histórico e auditoria com `ACTIVE -> SUSPENDED` (motivo) e `SUSPENDED -> ACTIVE`. Commit: `3c9bb27`.
- **2026-12-09, T5.1 (limpeza):** o Gustavo retirou o health check ("isso é algo de infra"; sem implantação, ninguém o usa), e com ele o RF-08. Ficou o que não é infraestrutura: `DatabaseController` removido; `/actuator` fora das rotas sem **Empresa** (`EXEMPT_PREFIXES` só com `/platform`); `spring.datasource.hikari.connection-timeout: 5000` no autenticador (decisão do Gustavo: 5 s, como os pools das **Empresas**; fecha a nota pendente da T3.2). Verificado: 112 testes (o teste das rotas isentas passou a usar só rotas de `/platform`). Com o `.jar`: `/database-test` = `404`; `/actuator/health` = `400 TENANT_REQUIRED` (rota comum agora); com o `postgres-auth` parado, `/tenant/info` e `/platform/tenants` = `500` em 5 s (`auth - Connection is not available, request timed out after 5012ms`), contra os 30 s da T3.2; autenticador de volta = `200`. Commit: `b8f574d`.
- **2026-12-09, T6.1:** `TenantIsolationIT` (Failsafe: roda no `./mvnw verify`; o `./mvnw test` segue só com os testes rápidos). **Decisões do Gustavo:** (1a) dois Postgres 17 descartáveis (Testcontainers 2.0.5), autenticador e **Empresas**, inicializados pelos mesmos scripts de `docker/`; (2a) perfil novo `test`: segredos fictícios gerados a cada execução (nada do `.env` local), `HeaderTenantResolver` em `dev` e `test`, `NoTenantResolver` em `!dev & !test`; (3) `ApiApplicationTests` apagado: o IT já sobe a aplicação inteira, e o `./mvnw test` não toca mais em banco (fecha a pendência da T2.7). Duas **Empresas** (`iso-a`, `iso-b`) criadas pelo `POST /platform/tenants` real. Tomcat com **uma thread só** (`threads.max=1`): toda requisição na mesma thread, o pior caso para um `ThreadLocal` esquecido. Prova: (1) 20 requisições alternadas, cada uma lê a própria `tenant_metadata`; (2) uma requisição sem header depois de uma da `iso-a` = `400 TENANT_REQUIRED`, e uma rota só do teste (`/platform/test/tenant-context`, fora do filtro) confirma a mesma thread e o contexto vazio; (3) o login da `iso-a` entra no próprio banco, mas no da `iso-b` o Postgres recusa (`permission denied for database`); (4) as respostas de `/platform/tenants` e `/{id}` não têm senha, nome de banco ou login, nem dado lido do banco da **Empresa** (RN-05). Containers sobem num bloco `static` (`Startables.deepStart`, em paralelo): com `PER_CLASS`, o Spring monta o contexto antes do ciclo do `@Container` (a primeira tentativa falhou com "Mapped port can only be obtained after the container is started"). Verificado: 111 unitários + 4 de integração (cerca de 16 s). Mutação do aceite: sem o `TenantContext.clear()` no filtro, o teste (2) falhou com `"http-nio-auto-1-exec-1\|iso-a"`, a mesma thread carregando a **Empresa** anterior. O Ryuk removeu os containers ao fim; nenhuma **Empresa** `iso-*` nos bancos locais. **Plano 001 concluído.** Commit: pendente.
