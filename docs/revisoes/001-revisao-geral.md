# Revisão 001: revisão geral do projeto (ciclos 001 a 003)

- **Data:** 2026-12-15
- **Escopo:** multi-tenant e *data source* das **Empresas**, tratamento de erros, coerência com o domínio de estacionamento, uso das classes, consultas (N+1) e documentação (`CLAUDE.md`, `GLOSSARY.md`, análises, ADRs e planos).
- **Base revisada:** o código dos ciclos 001 e 002, com cada achado conferido também no código do ciclo 003 (autenticação). O ciclo 003 em si (login, Sessões, Perfis) não foi revisado a fundo.
- **Não executado:** a suíte de testes. As contagens citadas são as do registro dos planos.
- **Status:** proposta. Nada aqui é decisão: cada item que mudar arquitetura passa pelo fluxo do projeto (`/analisar` → `/revisar-analise` → ADR → `/planejar`).

## 1. Resumo

O projeto está sólido para um PDI. O isolamento entre **Empresas** é *fail closed* (ADR 0002): o contexto é limpo no `finally`, com teste de mutação. Há verificação de integridade pela `tenant_metadata`, `REVOKE CONNECT`, senha em AES-GCM com o slug como AAD e o `TenantIsolationIT` cobrindo o domínio. Os erros seguem o `ProblemDetail` com `code` e `requestId`, e as decisões têm rastro.

Os achados abaixo não são de base. São lacunas no **ciclo de vida da Empresa**, na **escala das conexões**, na **consistência das exceções** e em **regras de estacionamento** que ainda não existem.

Severidade: **Alta** (dado errado, quebra ou contradição com um ADR), **Média** (custo real em produção ou na manutenção), **Baixa** (ajuste).

## 2. Multi-tenant e *data source* das Empresas

### M1 (Alta): Empresa reativada pode ficar com o schema defasado, sem nada que detecte
- As migrations da subida só rodam nas **Empresas** `ACTIVE` ([`TenantMigrationRunner.java:48`](../../src/main/java/com/myparking/api/tenancy/migration/TenantMigrationRunner.java#L48)).
- A reativação só muda o status ([`Tenant.java:173`](../../src/main/java/com/myparking/api/platform/Tenant.java#L173), [`TenantLifecycleService.java:39`](../../src/main/java/com/myparking/api/platform/TenantLifecycleService.java#L39)).
- A unidade de persistência das **Empresas** tem `hbm2ddl.auto=none` ([`TenantDataSourceConfig.java:61`](../../src/main/java/com/myparking/api/shared/config/TenantDataSourceConfig.java#L61)), então nenhuma divergência de schema é detectada.
- **Cenário:** a **Empresa** é suspensa → sai uma versão com a `V10` → a API reinicia (a suspensa não é migrada) → a **Empresa** é reativada. Ela volta `ACTIVE` sem a `V10`, e toda consulta que usa a coluna nova responde `500` até o próximo restart.
- **Sugestão:** migrar o banco da **Empresa** dentro da reativação, antes de gravar `ACTIVE` (falhou = `409`/`503` e continua `SUSPENDED`), ou migrar na subida todas as **Empresas** já provisionadas (`ACTIVE` e `SUSPENDED`). Um IT com esse cenário prova a correção.

### M2 (Alta): o login de runtime é dono do banco (menor privilégio, ADR 0004)
- O banco nasce com `OWNER parking_<slug>_user` ([`TenantDatabaseProvisioner.java:164`](../../src/main/java/com/myparking/api/tenancy/provisioning/TenantDatabaseProvisioner.java#L164)), e o pool do Hikari usa esse mesmo login.
- Qualquer falha de SQL no escopo da **Empresa** consegue `DROP TABLE`, `ALTER` e `TRUNCATE`, o que contradiz o espírito do ADR 0004.
- **Sugestão:** dois papéis por **Empresa**: `parking_<slug>_owner` (dono, usado só pelo Flyway) e `parking_<slug>_app` (só `SELECT/INSERT/UPDATE/DELETE`, via `GRANT` + `ALTER DEFAULT PRIVILEGES`). É uma decisão de arquitetura e merece um ADR.

### M3 (Alta): a conta de conexões não fecha com mais de uma instância, e os pools nunca são liberados
- O `CONNECTION LIMIT 10` vale por login **no servidor** ([`TenantDatabaseProvisioner.java:45`](../../src/main/java/com/myparking/api/tenancy/provisioning/TenantDatabaseProvisioner.java#L45)). O pool é de 5 **por instância** ([`TenantDataSourceFactory.java:40`](../../src/main/java/com/myparking/api/tenancy/routing/TenantDataSourceFactory.java#L40)).
  - Com 2 instâncias, o limite já está cheio.
  - Com 3, aparece `too many connections for role`, que vira `503`.
  - A "folga para o Flyway e o `psql`" só existe com uma instância.
- O mapa de pools ([`TenantRoutingDataSource.java:38`](../../src/main/java/com/myparking/api/tenancy/routing/TenantRoutingDataSource.java#L38)) só cresce. Cada `HikariDataSource` cria a própria thread de *housekeeper*, então N **Empresas** acessadas viram N threads e N pools vivos até a API parar.
- **Sugestão:**
  - Dimensionar o limite em função do número de instâncias (ou registrar a regra no ADR 0004).
  - Trocar o mapa por um cache com despejo que feche o pool ao remover (Caffeine + `removalListener`).
  - Compartilhar um `ScheduledExecutorService` entre os pools (`HikariConfig#setScheduledExecutor`).
  - Registrar o PgBouncer como evolução.

### M4 (Média): o pool é criado dentro do `computeIfAbsent`, com I/O
- [`TenantRoutingDataSource.java:59`](../../src/main/java/com/myparking/api/tenancy/routing/TenantRoutingDataSource.java#L59) faz três coisas dentro do `computeIfAbsent`: consulta o autenticador, abre a primeira conexão e roda a verificação de integridade. Isso pode levar cerca de 10 s (5 s + 5 s) no pior caso.
- O javadoc do `ConcurrentHashMap` pede que a função seja curta: enquanto ela roda, o *bin* fica travado, e outras **Empresas** que caem no mesmo *bin* esperam.
- **Sugestão:** guardar no mapa um `CompletableFuture`/*memoizer* (a criação roda fora da trava, e só uma thread cria) ou usar o `Caffeine.get(key, loader)`, que já trata isso. É bom de saber defender na apresentação.

### M5 (Média): o pool nunca é recriado
- Se `db_host`, `db_port` ou a senha mudarem, o pool antigo continua em uso até reiniciar a API. O ADR 0001 prevê mover uma **Empresa** de servidor, e a análise 001 prevê rotacionar a chave.
- **Sugestão:** um evento "conexão da Empresa alterada" que feche e remova o pool (`pools.remove(slug).close()`), útil também para M3.

### M6 (Média): `TenantAvailability` só zera no restart
- [`TenantAvailability.java:17`](../../src/main/java/com/myparking/api/tenancy/TenantAvailability.java#L17) vale por instância e sem prazo. Depois de corrigir uma migration ou um cadastro com falha de integridade, é preciso reiniciar **todas** as instâncias.
- **Sugestão:** um endpoint da plataforma "reavaliar Empresa" (migra, confere a integridade e limpa a marca), ou uma expiração da marca com nova tentativa.

### M7 (Baixa): autenticador fora do ar responde `500`
- Em [`TenantFilter.java:109`](../../src/main/java/com/myparking/api/tenancy/TenantFilter.java#L109), a falha na consulta do status vira `500 INTERNAL_ERROR`. Semanticamente é `503`, como o banco da **Empresa** fora do ar (ADR 0005).

## 3. Tratamento de erros e exceções

O funil do `GlobalExceptionHandler` está bom: `code` estável, `requestId`, política de log e busca da causa na cadeia. O problema está na **hierarquia**.

### E1 (Média): exceções de domínio misturam HTTP e não-HTTP
- `ConflictException` e `UnavailableException` não conhecem HTTP (decisão 2b da T2.6). Já os `404` de domínio estendem `ApiException`, que carrega `HttpStatus`: [`UnitNotFoundException.java:7`](../../src/main/java/com/myparking/api/tenant/unit/UnitNotFoundException.java#L7) e [`StayNotFoundException.java:7`](../../src/main/java/com/myparking/api/tenant/stay/StayNotFoundException.java#L7).
- No mesmo pacote `stay`, [`StayAlreadyClosedException`](../../src/main/java/com/myparking/api/tenant/stay/StayAlreadyClosedException.java#L10) é agnóstica e `StayNotFoundException` não é.
- Exceções criadas inline, com o código em texto solto:
  - `PRICE_TABLE_REQUIRED` ([`StayService.java:84`](../../src/main/java/com/myparking/api/tenant/stay/StayService.java#L84));
  - `STAY_BUSY` ([`StayService.java:140`](../../src/main/java/com/myparking/api/tenant/stay/StayService.java#L140));
  - `VEHICLE_NOT_IN_CATALOG` como `ApiException(HttpStatus.BAD_REQUEST)` dentro do service ([`StayService.java:193`](../../src/main/java/com/myparking/api/tenant/stay/StayService.java#L193));
  - `INVALID_SORT` ([`TenantQueryService.java:65`](../../src/main/java/com/myparking/api/platform/TenantQueryService.java#L65)).
- **Sugestão:**
  - Exceções de domínio sem HTTP: `NotFoundException`, `ConflictException`, `BusinessRuleException`.
  - Um `enum ErrorCode` como catálogo único dos códigos (é o contrato com o front).
  - O status HTTP decidido só no `GlobalExceptionHandler`. `ApiException` fica para o que é de fato da camada web (filtros, parâmetros).
- Vale discutir também se `PRICE_TABLE_REQUIRED` é `409` ou `422` (regra de negócio não atendida, sem conflito de concorrência).

### E2 (Média): o log do `500` pode levar a placa (D27, LGPD)
- [`GlobalExceptionHandler.java:213`](../../src/main/java/com/myparking/api/shared/error/GlobalExceptionHandler.java#L213) registra `ex.getMessage()`.
- Uma `DataIntegrityViolationException` não traduzida na `stay` (uma CHECK, por exemplo) traz o `Failing row contains (..., ABC1234, ...)` do Postgres, e a placa vai para o log.
- **Sugestão:** para violações de restrição, logar só o nome da restrição (`ConstraintViolations.nameOf`) e o SQLState.

### E3 (Baixa): invariantes do domínio viram `500`
- É uma decisão consciente (2A da T3.1): o DTO responde o `400`, e o domínio é a última defesa. Fica registrado só como ponto de atenção: todo caminho novo que crie `PriceRates`, `LicensePlate` ou `Tenant.suspend` sem passar por um DTO validado transforma erro do cliente em `500`.

## 4. Coerência com o domínio de estacionamento

### D1 (Alta): não existe capacidade (vagas) da Unidade
- O **Check-in** não confere lotação. É a regra mais básica de um estacionamento, e não aparece em nenhum documento, nem como "fora do escopo".
- **Sugestão:** capacidade por tipo de veículo na **Unidade** (carro/moto) e `409 UNIT_FULL` no **Check-in**. A concorrência é igual à da RN-07: contar e gravar tem a mesma corrida (*check-then-act*). As saídas são uma trava na linha da **Unidade** (`FOR UPDATE`) ou um contador com `UPDATE ... SET ocupadas = ocupadas + 1 WHERE ocupadas < capacidade`. É um bom exercício para o ADR 0010.

### D2 (Média): a mesma placa pode estar aberta em duas Unidades
- O índice `ux_stay_open_plate` é por (`unit_id`, `license_plate`) (V5, D13). A recomendação na análise 002 era a **Empresa** inteira, porque um carro não está em dois lugares ao mesmo tempo.
- **Sugestão:** rever a D13, ou registrar o motivo de negócio da escolha (por exemplo, placa clonada ou erro de digitação em outra **Unidade** não pode travar o **Check-in**).

### D3 (Média): não há como corrigir ou cancelar um Check-in
- Uma placa digitada errada só sai por **Checkout**, que gera cobrança e um histórico falso, e ainda bloqueia o **Check-in** da placa certa se coincidir. O cancelamento está "fora do ciclo" na análise 002, mas é um problema operacional diário.
- **Sugestão:** `POST /stays/{id}/cancel` com motivo e quem cancelou, e um status explícito da **Estadia** (`OPEN`, `CLOSED`, `CANCELLED`) no lugar de inferir tudo por `check_out_at`.

### D4 (Baixa): lacunas já registradas como evolução
- Forma de pagamento, **Mensalista**, histórico e faturamento, e **Tabela de preços** com vigência futura.
- O fuso da **Unidade** não é necessário para o cálculo (RN-12 conta períodos de 24h), mas será necessário no primeiro relatório "faturamento do dia".

## 5. Uso das classes e design

### C1 (Média): entidades saem do service e são mapeadas fora da transação
- Os controllers recebem a entidade e montam o DTO depois do fim da transação, com o open-in-view desligado.
- O ciclo 003 já precisou contornar isso: `@EntityGraph` na lista e `Hibernate.initialize(stay.getCheckInBy())` no **Checkout** ([`StayService.java:147`](../../src/main/java/com/myparking/api/tenant/stay/StayService.java#L147)).
- Um campo novo no DTO que toque outra associação LAZY vira `LazyInitializationException` → `500`, e só aparece em teste de integração.
- **Sugestão:** mapear para o DTO dentro do service (ou consultar direto em projeção/DTO). A fronteira da transação passa a dizer o que é carregado.

### C2 (Baixa): ciclo entre os pacotes `platform` e `tenancy`
- [`TenantRegistry`](../../src/main/java/com/myparking/api/tenancy/TenantRegistry.java#L21) (tenancy) depende do `TenantRepository` (platform), e o `TenantProvisioningService` (platform) depende de `tenancy.provisioning`.
- **Sugestão:** ArchUnit para proibir o ciclo e, de quebra, para exigir `@TenantTransactional` (e nunca `@Transactional` sem nome) em tudo do pacote `tenant`. Hoje isso é garantido pelo `TenantTransactionalTest`, serviço por serviço.

### C3 (Baixa): `Instant.now()` onde o resto usa o `Clock`
- [`TenantProvisioningService.java:153`](../../src/main/java/com/myparking/api/platform/TenantProvisioningService.java#L153). É uma decisão consciente (3A da T1.1 do plano 002), mas o intervalo `stale-after` fica sem teste de limite.

### C4 (Baixa): a lista de Empresas carrega a entidade inteira, com a senha cifrada
- [`TenantQueryService.java:49`](../../src/main/java/com/myparking/api/platform/TenantQueryService.java#L49). Está anotado como observação na T2.5c do plano 001, mas não virou tarefa. Uma projeção por classe (como a `TenantStatusView`) resolve.

## 6. Consultas e N+1

**Hoje não há N+1.**
- Os DTOs leem só os ids dos proxies LAZY.
- O histórico da **Empresa** usa `@EntityGraph`.
- Quem fez o **Check-in** e o **Checkout** vem por `@EntityGraph` ([`StayRepository.java:25`](../../src/main/java/com/myparking/api/tenant/stay/StayRepository.java#L25)).

Pontos de atenção:

- **N1 (Média): nada protege contra um N+1 futuro.** A ausência hoje vem do cuidado de cada tarefa, sem um teste que a garanta.
  - **Sugestão:** um teste que conte as consultas das rotas de lista (Hibernate `Statistics` ou *datasource-proxy*), no mesmo espírito dos testes de mutação: transforma "não há N+1" de afirmação em prova.
- **N2 (Baixa): consultas que dá para juntar.**
  - `existsById` + consulta em `PriceTableService.current` e em `StayService.listOpen` ([`StayService.java:103`](../../src/main/java/com/myparking/api/tenant/stay/StayService.java#L103)).
  - O **Check-in** faz até 5 idas ao banco antes do `INSERT` (escopo do Operador, **Unidade**, **Tabela de preços**, placa em aberto, quem está na Sessão).
  - Não é problema no volume atual; é material para a apresentação.
- **N3 (informativo): o Checkout faz SELECTs separados de propósito.** Primeiro a **Estadia** com `FOR UPDATE`, depois a versão da **Tabela** e quem fez o **Check-in**. Isso evita travar linhas de outras tabelas. Vale explicar na apresentação.

## 7. Documentação

- **DOC1 (Alta, processo): o PR #3 (ciclo 003) foi mergeado na `feature/002-check-in-checkout`, e não na `main`.** O PR #2 já tinha levado a branch para a `main`, então os 24 commits da autenticação ficaram fora da `main`. A correção é um PR `feature/002-check-in-checkout → main`.
- **DOC2 (Média): não há `README.md`.** Para um projeto que será apresentado, falta o "como subir":
  - pré-requisitos (Java 21, Docker);
  - `.env` a partir do `.env.example`, com `openssl rand -base64 32` para as chaves;
  - `docker compose up -d` e `./mvnw spring-boot:run`;
  - o login pelo `docs/scripts/login.sh`;
  - `./mvnw verify`;
  - um mapa para `docs/`.
- **DOC3 (Baixa): status dos planos.** O plano 001 diz "em andamento", mas o registro termina com "Plano 001 concluído". O plano 002 diz "em andamento" com todas as tarefas `[x]`.
- **DOC4 (Baixa): trechos desatualizados da análise 001.**
  - O cabeçalho não lista o ADR 0007.
  - A tabela de riscos ainda traz o cache Caffeine (DoS) e a *readiness* "dependendo só do autenticador", retirados na T3.2 e na T5.1.
  - A seção 6 ainda explica Caffeine e *liveness/readiness* sem a nota de que saíram.
- **DOC5 (Baixa): RN-05 e o teste de isolamento.** O ADR 0014 substituiu a RN-05 (o **Admin** passa a atuar nas **Empresas**). Vale conferir se o item 4 do `TenantIsolationIT` ("a plataforma não devolve dados operacionais") e a rastreabilidade do plano 001 ainda descrevem a regra vigente.

## 8. Prioridade sugerida

- [ ] **DOC1:** levar o ciclo 003 para a `main`.
- [ ] **M1:** migrar na reativação, com o IT do cenário.
- [ ] **M2:** papel dono (Flyway) separado do papel de runtime (só DML), com ADR.
- [ ] **M3:** `CONNECTION LIMIT` × pool por instância, despejo de pools ociosos e *housekeeper* compartilhado.
- [ ] **E1:** hierarquia de exceções sem HTTP e catálogo `ErrorCode`.
- [ ] **D1:** capacidade da **Unidade** (com a corrida tratada).
- [ ] **D3:** cancelamento de **Check-in** e status explícito da **Estadia**.
- [ ] **N1:** teste que conta consultas nas listas.
- [ ] **DOC2 a DOC5:** README e ajustes nos documentos.
- [ ] Demais itens (M4 a M7, E2, E3, D2, D4, C1 a C4, N2) conforme o tempo do PDI.
