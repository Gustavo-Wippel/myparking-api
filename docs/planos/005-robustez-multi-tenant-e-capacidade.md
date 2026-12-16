# Plano 005: Robustez do multi-tenant e Capacidade da Unidade

- **Análise:** [005](../analises/005-robustez-multi-tenant-e-capacidade.md)
- **ADRs:** [0021](../decisoes/0021-dono-do-banco-separado-do-login-da-aplicacao.md), [0022](../decisoes/0022-pools-em-cache-e-limite-por-instancia.md), [0023](../decisoes/0023-capacidade-com-contador-por-tipo.md)
- **Status:** implementado (2026-12-15)
- **Branch:** `feature/005-robustez-e-capacidade` (a partir do `main`, com PR)

## Decisões tomadas no planejamento

- **Ordem:** os papéis (Fase 1) vêm antes do cache de pools (Fase 2), porque a Fase 2 abre o pool com o login `_app`; a **Capacidade** (Fase 3) não depende das duas e fica por último, para fechar o ciclo com o que o front vai consumir.
- **Os experimentos viram testes de integração**, e o roteiro para repetir ao vivo na apresentação fica em `docs/apresentacao.md`. Zerar o `dev` (`docs/scripts/zerar-dev.sh`) é do Gustavo, no momento que ele escolher: os bancos do `dev` de hoje ainda usam o `parking_<slug>_user` e deixam de abrir depois do merge.

## Fase 1: o dono do banco separado do login da aplicação (M2, ADR 0021)
Ao fim desta fase: toda **Empresa** nova nasce com `parking_<slug>_owner` (sem login, dono de tudo) e `parking_<slug>_app` (só DML), e o pool não consegue `DROP TABLE`.

- [x] **T1.1: Os nomes dos dois papéis**
  - **O que:** `TenantDatabaseNames` passa a derivar `ownerRole` (`parking_<slug>_owner`) e `appLogin` (`parking_<slug>_app`) no lugar do `username` (`_user`); a regra dos identificadores passa a `^parking_[a-z0-9_]{1,51}$` (achado da revisão: `_owner` não cabia).
  - **Arquivos:** `tenancy/TenantDatabaseNames.java`, `TenantDatabaseNamesTest`.
  - **Conceito:** lista permitida (*allowlist*) para identificadores que vão concatenados em DDL; o limite de 63 caracteres do Postgres (`NAMEDATALEN`).
  - **Aceite:** um slug de 45 caracteres gera os três nomes válidos; um nome com 52 caracteres depois do prefixo é recusado (RF-02).
  - **Verificar:** `./mvnw test -Dtest=TenantDatabaseNamesTest`

- [x] **T1.2: O provisionamento com dois papéis e os privilégios padrão**
  - **O que:** no `TenantDatabaseProvisioner`:
    1. cria o `_owner` (`NOLOGIN`) e o `_app` (`LOGIN`, `CONNECTION LIMIT`) e concede os dois ao provisionador com `SET TRUE, INHERIT FALSE`;
    2. cria o banco com `OWNER _owner`, revoga tudo de `PUBLIC` e concede `CONNECT` ao `_app` e ao provisionador;
    3. conectado ao banco novo como o provisionador, com `SET ROLE _owner`, roda o `ALTER DEFAULT PRIVILEGES`;
    4. roda o Flyway como o provisionador, assumindo o dono por um *callback* `afterConnect`;
    5. faz os `REVOKE` na `flyway_schema_history` e na `tenant_metadata` e grava a `tenant_metadata` como o dono.

    A senha cifrada do cadastro passa a ser a do `_app` (`db_username` = `_app`). As migrations ficam num componente comum (`TenantFlyway`), que a T1.3 reaproveita.
  - **Arquivos:** `tenancy/provisioning/TenantDatabaseProvisioner.java`, `tenancy/migration/TenantFlyway.java` (novo), `platform/TenantProvisioningService.java`, testes do provisionamento.
  - **Conceito:** dono × privilégio; privilégios padrão valem por banco e só para objetos futuros (a ordem importa); `SET ROLE` e o `CONNECT` conferido antes dele; a armadilha da `flyway_schema_history`.
  - **Aceite:** o provisionamento de uma **Empresa** nova termina `ACTIVE`; as tabelas pertencem ao `_owner`; o `_app` insere numa tabela com coluna *identity* sem `GRANT` na sequência (experimento da análise, seção 6) (RF-02, RF-03).
  - **Verificar:** `./mvnw verify -Dit.test=TenantProvisioningIT` (e os ITs que provisionam **Empresas**)

- [x] **T1.3: As migrations da subida como o dono**
  - **O que:** `TenantMigrator` deixa de conectar com a senha da **Empresa** e passa a usar o `TenantFlyway` (provisionador + `SET ROLE _owner`). O `TenantMigrationRunner` não muda.
  - **Arquivos:** `tenancy/migration/TenantMigrator.java`, `TenantMigrationRunnerTest` e o IT da subida.
  - **Conceito:** a mesma credencial para provisionar e migrar (consequência aceita no ADR 0021); o *advisory lock* do Flyway continua valendo com o `SET ROLE`.
  - **Aceite:** uma migration nova aplicada na subida cria a tabela com o `_owner` como dono, e o `_app` já tem DML nela pelos privilégios padrão (RF-03).
  - **Verificar:** IT que roda o runner com uma migration de teste a mais

- [x] **T1.4: A prova do menor privilégio e os scripts**
  - **O que:**
    - um IT que lê o catálogo (`has_table_privilege`, `pg_tables.tableowner`) e confere que o `_app` tem só `SELECT/INSERT/UPDATE/DELETE` nas tabelas de domínio, só `SELECT` na `tenant_metadata` e nada na `flyway_schema_history` (RN-09);
    - o experimento: o `_app` tenta `DROP TABLE stay`, `TRUNCATE` e `ALTER TABLE` e recebe `42501` (*insufficient_privilege*);
    - os helpers dos testes (`tenantDatabase`) usam o `_app`;
    - o `limpar-e2e.sh` apaga os papéis `_owner` e `_app`.
  - **Arquivos:** `TenantPrivilegesIT` (novo), `AbstractIntegrationTest`, `TenantIsolationIT`, `docs/scripts/limpar-e2e.sh`.
  - **Conceito:** testar segurança pelo que o banco **diz** (catálogo), e não pela ausência de erro, como o `verifyNoPublicPrivileges` já faz.
  - **Aceite:** o IT falha se um `GRANT` a mais aparecer; o isolamento entre **Empresas** continua verde (RN-09).
  - **Verificar:** `./mvnw verify`

## Fase 2: conexões para N instâncias e pools com despejo (M3, M4, ADR 0022)
Ao fim desta fase: o limite de conexões fecha para N instâncias, um pool sem uso sai da memória sem derrubar transação, e a criação de um pool não atrasa as outras **Empresas**.

- [x] **T2.1: O limite calculado por instância**
  - **O que:** a propriedade `myparking.tenancy.instances` (padrão 1) e o cálculo `N × 5 + 2` num lugar só. O provisionamento aplica o limite no `_app`, e a subida o reaplica (`ALTER ROLE`, pelo provisionador) em todas as **Empresas** provisionadas, inclusive as suspensas.
  - **Arquivos:** `tenancy/routing/TenantDataSourceFactory.java` (o tamanho do pool), `tenancy/provisioning/*`, `TenantMigrationRunner` (ou um runner próprio), `application.yaml`.
  - **Conceito:** os três limites (`max_connections`, `CONNECTION LIMIT`, pool) e por que não aumentar o pool.
  - **Aceite:** com N = 3, o `rolconnlimit` do `_app` é 17; mudando N e reiniciando, as **Empresas** existentes recebem o limite novo (RF-04).
  - **Verificar:** IT que lê o `pg_roles.rolconnlimit`

- [x] **T2.2: Os pools num `AsyncCache` (criação fora da trava)**
  - **O que:** o `TenantRoutingDataSource` troca o `ConcurrentHashMap` por um `AsyncCache<String, HikariDataSource>` do Caffeine; a criação roda num executor, fora da trava; uma promessa que falha sai do cache; a `CompletionException` é desembrulhada para continuar `503 TENANT_UNAVAILABLE`.
  - **Arquivos:** `pom.xml` (Caffeine, versão do Spring Boot), `tenancy/routing/TenantRoutingDataSource.java`, `TenantRoutingDataSourceTest` (novo).
  - **Conceito:** *memoizer*; por que o `computeIfAbsent` (e o `Cache.get` comum) não deve fazer I/O; `CompletableFuture`.
  - **Aceite:** 20 threads pedindo a mesma **Empresa** criam um pool só; uma **Empresa** com criação lenta não atrasa outra; uma falha na criação não fica guardada (RF-05).
  - **Verificar:** `./mvnw test -Dtest=TenantRoutingDataSourceTest`

- [x] **T2.3: O despejo seguro e a thread de manutenção compartilhada**
  - **O que:** `expireAfterAccess` configurável (10 min); o *removal listener* fecha o pool só com `getActiveConnections() == 0`, senão adia; um `ScheduledExecutorService` da aplicação em todos os pools (`setScheduledExecutor`), fechado no `destroy()`; se o pool já estiver fechado na hora de pegar a conexão, tenta uma vez com um pool novo. `INFO` ao criar e ao despejar.
  - **Arquivos:** `tenancy/routing/*`, `TenantRoutingDataSourceTest`.
  - **Conceito:** cache com despejo e *removal listener*; o `close()` do Hikari aborta conexões em uso; relógio falso (`Ticker`) para testar tempo sem esperar.
  - **Aceite:** com o relógio avançado, um pool ocioso é fechado e recriado na próxima requisição (com a verificação de integridade); um pool com conexão em uso não é fechado até ela voltar; uma thread de manutenção para todos os pools (RF-05).
  - **Verificar:** `./mvnw test -Dtest=TenantRoutingDataSourceTest` e `./mvnw verify`

- [x] **T2.4: O experimento das três instâncias**
  - **O que:** um IT que simula três instâncias (três pools do `_app` da mesma **Empresa**, cheios) e mostra o `too many connections for role` com o limite antigo (10) e o sucesso com N = 3; o roteiro para repetir ao vivo (três `spring-boot:run` em portas diferentes) em `docs/apresentacao.md`.
  - **Arquivos:** `ConnectionLimitIT` (novo), `docs/apresentacao.md`.
  - **Conceito:** o limite é do servidor, não da instância.
  - **Aceite:** o IT reproduz o erro e a correção (RF-04).
  - **Verificar:** `./mvnw verify -Dit.test=ConnectionLimitIT`

## Fase 3: a Capacidade da Unidade (ADR 0023)
Ao fim desta fase: a **Unidade** tem **Capacidade** e **Política de lotação**, o **Check-in** e o **Checkout** mantêm a **Ocupação**, e o front tem o endpoint de **Vagas**.

- [x] **T3.1: A tabela `unit_capacity` e o domínio**
  - **O que:** a migration `V10__unit_capacity.sql`:
    - `over_capacity_allowed boolean NOT NULL DEFAULT false` na `unit`;
    - `unit_capacity (unit_id, vehicle_type, capacity, occupancy)` com chave primária composta e `CHECK` de não negativos e de `capacity <= 9999`.

    A entidade `UnitCapacity`, com as regras no domínio:
    - `occupy(policy)`: recusa com `UNIT_FULL`;
    - `release()`: nunca negativa;
    - `changeCapacity(nova)`: só valida se mudou; recusa abaixo da **Ocupação** com `CAPACITY_BELOW_OCCUPANCY`.
  - **Arquivos:** `db/migration/tenant/V10__unit_capacity.sql`, `tenant/unit/UnitCapacity.java`, `UnitCapacityRepository.java`, `Unit.java`, `UnitCapacityTest` (novo).
  - **Conceito:** dado derivado guardado e a invariante que o protege; `CHECK` como última linha de defesa (ADR 0010).
  - **Aceite:** testes de unidade das regras: lotada recusa ou passa conforme a política; diminuir para baixo da **Ocupação** recusa; mesmo valor passa (RN-01, RN-02, RN-03, RN-05).
  - **Verificar:** `./mvnw test -Dtest=UnitCapacityTest`

- [x] **T3.2: Cadastro e edição da Unidade com Capacidade e Política**
  - **O que:**
    - `UnitRequest` passa a exigir `capacity.car` e `capacity.motorcycle` (0 a 9.999) e `overCapacityAllowed` (padrão `false`), e o `UnitResponse` os devolve;
    - o cadastro cria as duas linhas;
    - a edição trava as linhas (`PESSIMISTIC_WRITE`) antes de mudar a **Capacidade**;
    - `409 CAPACITY_BELOW_OCCUPANCY` passa pelo handler global;
    - a matriz de permissões ganha os campos novos nos corpos.
  - **Arquivos:** `tenant/unit/dto/*`, `UnitService.java`, `UnitController.java`, `src/test/resources/authorization-matrix.json`, `UnitIT`.
  - **Conceito:** a mesma trava para quem edita e para quem ocupa: sem ela, a edição lê uma **Ocupação** velha.
  - **Aceite:** cadastro sem **Capacidade** responde `400`; com ela, `201` e a resposta traz a configuração; diminuir abaixo da **Ocupação** responde `409` (RF-06, RN-01, RN-05, RN-07).
  - **Verificar:** `./mvnw verify -Dit.test=UnitIT`

- [x] **T3.3: O Check-in e o Checkout mantêm a Ocupação**
  - **O que:** o **Check-in**, depois da checagem da placa em aberto, trava a linha do tipo e chama `occupy`; o **Checkout**, depois de travar a **Estadia**, trava a linha do tipo e chama `release`. É o mesmo `lock_timeout` de 3 s (estourou: `409`, como o `STAY_BUSY`).
  - **Arquivos:** `tenant/stay/StayService.java`, `UnitCapacityRepository.java`, `StayServiceTest`, `StayIT`, `CheckoutIT`, `CapacityConcurrencyIT` (novo).
  - **Conceito:** a corrida "conta, depois grava" e a trava pessimista (ADR 0010); a ordem das travas.
  - **Aceite:**
    - a **Unidade lotada** com "recusar" responde `409 UNIT_FULL`, e com "permitir" passa;
    - uma placa já em aberto responde `STAY_ALREADY_OPEN` mesmo lotada;
    - depois de 30 **Check-ins** e **Checkouts** simultâneos numa **Unidade** de **Capacidade** 10, a **Ocupação** é igual às **Estadias** em aberto e nunca passou de 10 (RF-07, RN-02, RN-03, RN-04).
  - **Verificar:** `./mvnw verify -Dit.test='StayIT,CheckoutIT,CapacityConcurrencyIT'`

- [x] **T3.4: O endpoint de Vagas**
  - **O que:** `GET /units/occupancy` devolve, para cada **Unidade** ao alcance (`UnitScope`): id, nome, endereço, `overCapacityAllowed` e, por tipo, `capacity`, `occupancy` e `available` (nunca negativo). Uma consulta, sem N+1. Todos os **Perfis** de **Empresa**; entra na matriz.
  - **Arquivos:** `tenant/unit/UnitOccupancyController.java` (ou no `UnitController`), `dto/UnitOccupancyResponse.java`, `UnitRepository.java`, `authorization-matrix.json`, `UnitOccupancyIT` (novo).
  - **Conceito:** projeção direto para DTO numa consulta (o C1 da revisão, aplicado onde é novo); configuração × estado vivo (D20).
  - **Aceite:** o **Operador** vê só as **Unidades** dele; com 43 carros numa **Capacidade** de 40, `available` é 0 e `occupancy` é 43 (RF-08, RN-06, RN-07).
  - **Verificar:** `./mvnw verify -Dit.test=UnitOccupancyIT`

## Fase 4: fechamento
- [x] **T4.1: Documentos e PR**
  - **O que:**
    - a seção "Impacto no front" da análise vira uma lista pronta para o plano do front;
    - `docs/apresentacao.md` ganha os roteiros (o `DROP TABLE` recusado e as três instâncias);
    - o `CLAUDE.md` é atualizado se algo do contexto técnico mudou (dois papéis por **Empresa**);
    - abre o PR.
  - **Arquivos:** `docs/*`, `CLAUDE.md`.
  - **Aceite:** `./mvnw verify` verde; PR aberto com o resumo do ciclo.

## Para estudar (apresentação do PDI)
Tópicos que o Gustavo marcou para estudar antes de apresentar.

(vazio)

## Rastreabilidade
| Requisito | Tarefas |
|---|---|
| RF-01, RN-08 (M1) | fora do ciclo (D13) |
| RF-02 | T1.1, T1.2 |
| RF-03 | T1.2, T1.3 |
| RF-04 | T2.1, T2.4 |
| RF-05 | T2.2, T2.3 |
| RF-06 | T3.2 |
| RF-07 | T3.3 |
| RF-08 | T3.4 |
| RN-01 | T3.1, T3.2 |
| RN-02 | T3.1, T3.3 |
| RN-03 | T3.1, T3.3 |
| RN-04 | T3.3 |
| RN-05 | T3.1, T3.2 |
| RN-06 | T3.4 |
| RN-07 | T3.2, T3.4 |
| RN-09 | T1.4 |

## Registro de implementação
(preenchido por /implementar: data, tarefa, resumo, commit)

| Data | Tarefa | Resumo |
|---|---|---|
| 2026-12-15 | T1.1 a T1.4 | Dois papéis por Empresa: `_owner` (NOLOGIN, dono) e `_app` (só DML). O Flyway assume o dono pelo `options=-c role=...` do driver, e não pelo *callback* `afterConnect` previsto (o ADR 0021 registra o porquê). O provisionador ganhou `CONNECT` no banco da Empresa (achado da revisão). `TenantPrivilegesIT` prova pelo catálogo e pelo `42501`; a cobertura da T1.3 ("tabela nova pelo dono, DML para o `_app`") ficou nesse IT, com uma tabela criada depois das migrations. |
| 2026-12-15 | T2.1 | `TenancySettings` (`instances`, `pool-idle-expiry`), limite `N × 5 + 2`; `ConnectionLimitRunner` reaplica o limite na subida, suspensas inclusive. |
| 2026-12-15 | T2.2, T2.3 | `AsyncCache` do Caffeine com criação numa thread virtual, `expireAfterAccess`, `Scheduler` (despejo sem depender de tráfego) e *removal listener* que só fecha sem conexão em uso (nova tentativa a cada 5 s; fecha à força depois de 5 min, com WARN). Thread de manutenção compartilhada pelos pools. O `TenantRoutingDataSourceTest` antigo (pacote `tenancy`) foi juntado ao novo, em `tenancy.routing`. |
| 2026-12-15 | T2.4 | `ConnectionLimitIT`: com o limite 10, a 11ª conexão recebe `53300`; com N = 3 (17), as 15 cabem. Roteiro ao vivo em `docs/apresentacao.md`. |
| 2026-12-15 | T3.1 | `V10__unit_capacity.sql` e `UnitCapacity`. As Unidades que já existissem ganham Capacidade 0 e a Ocupação contada das Estadias em aberto: sem as linhas, o Check-in e a edição dariam 500. Não afeta o `dev` (zerado) nem os testes (bancos novos). |
| 2026-12-15 | T3.2 | `capacity.car`/`capacity.motorcycle` obrigatórios, `overCapacityAllowed` opcional (padrão recusar). A edição trava as duas linhas na ordem CAR, MOTORCYCLE. A lista busca as Capacidades numa consulta só. |
| 2026-12-15 | T3.3 | Check-in: placa em aberto, depois trava a linha do tipo, depois lê a Política numa consulta própria (depois da trava, para ver uma edição que acabou de gravar). Trava ocupada por mais de 3 s: `409 UNIT_BUSY`. `CapacityConcurrencyIT`: 30 Check-ins e 5 Checkouts simultâneos, numa Capacidade de 10. |
| 2026-12-15 | T3.4 | `GET /units/occupancy`: projeção para record (`select new`) numa consulta com `join ... on`, agrupada no service. O alcance do Operador está no `OperatorUnitsIT`. |
| 2026-12-15 | T4.1 | Impacto no front (seção 9 da análise) com o contrato final; roteiros na apresentação (seção 10); `CLAUDE.md`. Ajuste de ambiente: `mail.smtp.localhost` e `mail.host` no perfil de teste (o DNS reverso desta máquina levava 4,5 s por busca, e cada e-mail, uns 18 s). |
