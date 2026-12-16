# Análise 005: Robustez do multi-tenant e Capacidade da Unidade (achados de severidade Alta da revisão 001)

- **Status:** aprovada
- **Data:** 2026-12-15 (revisada no mesmo dia)
- **Origem:** [revisão 001](../revisoes/001-revisao-geral.md) (PR #5), achados de severidade **Alta**: M1, M2, M3 e D1, mais o M4 (Média), puxado por morar no mesmo código do M3. O M1 saiu na D13
- **ADRs relacionados:** [0021](../decisoes/0021-dono-do-banco-separado-do-login-da-aplicacao.md), [0022](../decisoes/0022-pools-em-cache-e-limite-por-instancia.md), [0023](../decisoes/0023-capacidade-com-contador-por-tipo.md). Esta análise **muda** o [0004](../decisoes/0004-menor-privilegio-nos-bancos.md) (papéis do banco e `CONNECTION LIMIT`) e **estende** o [0006](../decisoes/0006-ciclo-de-vida-da-empresa.md) (reativação) e o [0010](../decisoes/0010-concorrencia-no-check-in-e-no-checkout.md) (corrida no Check-in)
- **Glossário:** [GLOSSARY.md](../../GLOSSARY.md), seção "Estacionamento" (**Vaga**, **Capacidade**, **Ocupação**, **Unidade lotada**, **Política de lotação**, acrescentados nesta análise)

## 1. Objetivo

A revisão geral encontrou quatro problemas que podem quebrar a API ou contradizer um ADR:

1. Uma **Empresa** reativada pode voltar com o banco desatualizado e responder `500` (M1).
2. O login que atende as requisições é dono do banco e consegue apagar tabelas (M2).
3. A conta de conexões só fecha com uma instância da API, e os pools nunca são liberados (M3).
4. A **Unidade** não tem **Capacidade**: o **Check-in** nunca recusa por lotação (achado D1 da revisão), que é a regra mais básica de um estacionamento.

Os três primeiros são sobre **operar** o multi-tenant com segurança: subir versões, escalar instâncias e limitar o estrago de um bug. O quarto é uma regra de negócio que falta.

## 2. O que o Gustavo quer aprender

Por prioridade, combinada na entrevista:

1. **Papéis e privilégios do PostgreSQL (aprofundar):** papel (*role*) × login, dono (`OWNER`), `GRANT`/`REVOKE`, privilégios padrão (`ALTER DEFAULT PRIVILEGES`), papel sem login (`NOLOGIN`) assumido com `SET ROLE`. É menor privilégio na prática: o login das requisições só lê e grava dados, nunca muda a estrutura.
2. **Pool de conexões e cache com despejo (aprofundar):** como o HikariCP funciona por dentro (*housekeeper*, `idleTimeout`, o que o `close()` faz com conexões em uso), como dimensionar um pool para N instâncias, cache com despejo (*eviction*) e por que o `computeIfAbsent` não deve fazer I/O.
3. **Ciclo de vida das migrations (um pouco):** *schema drift* (o banco fica numa versão diferente da que o código espera) e quando o Flyway roda. O M1 saiu do ciclo (D13), então este tema fica só como conceito (seção 6) e no Flyway rodando como o dono (D14).
4. **Concorrência no contador de Vagas (sem aprofundar):** precisa estar correto, mas reaproveita o que o ADR 0010 já ensinou.

## 3. Estado atual

**Já existe:**
- `TenantMigrationRunner` migra, na subida, só as **Empresas** `ACTIVE` (`registry.findActiveConnections()`). `Tenant.reactivate` e `TenantLifecycleService.reactivate` só mudam o status, numa transação do autenticador.
- `TenantDatabaseProvisioner` cria **um** login por **Empresa** (`parking_<slug>_user`, `CONNECTION LIMIT 10`), cria o banco com ele como dono (`CREATE DATABASE ... OWNER`) e roda o Flyway conectado como ele. Então ele é dono do banco e de **todas** as tabelas. O provisionador recebe esse login com `SET TRUE, INHERIT FALSE`, ou seja, pode assumir o papel quando pede, mas não herda o acesso.
- `TenantMigrator` (subida) também conecta como o login da **Empresa**.
- `TenantDataSourceFactory` abre o pool do Hikari com esse mesmo login: no máximo 5 conexões, nenhuma parada (`minimumIdle 0`), fecha conexões paradas em 2 minutos e espera no máximo 5 s por uma conexão. Antes de entregar o pool, faz a verificação de integridade (`tenant_metadata`).
- `TenantRoutingDataSource` guarda os pools num `ConcurrentHashMap` que **só cresce** (esvazia no `destroy()`, quando a API para). O pool é criado **dentro** do `computeIfAbsent`, com I/O: consulta o autenticador, abre a primeira conexão e verifica a integridade.
- `Unit`: nome e endereço. Não tem **Capacidade**.
- `StayService.checkIn`: confere o alcance, o Catálogo, a **Tabela de preços** e a placa em aberto (duas camadas, ADR 0010). O **Checkout** trava a **Estadia** com `PESSIMISTIC_WRITE` e `lock_timeout` de 3 s.

**Falta:** migrar na reativação, separar o dono do banco do login da aplicação, dimensionar o limite por instância, despejar pools ociosos, criar o pool fora da trava e toda a **Capacidade** (cadastro, contador, recusa e consulta).

## 4. Escopo

- **Dentro:**
  - **M2:** dois papéis por **Empresa**: o **dono** (estrutura, só as migrations usam) e o **da aplicação** (só dados, usado pelo pool).
  - **M3:** limite de conexões calculado a partir do número de instâncias, despejo dos pools ociosos e uma thread de manutenção compartilhada entre os pools.
  - **M4:** criar o pool fora da trava do mapa.
  - **Capacidade da Unidade:** **Capacidade** por tipo e **Política de lotação** no cadastro da **Unidade**, a **Ocupação** atualizada no **Check-in** e no **Checkout**, a recusa da **Unidade lotada** e um endpoint de **Vagas** por **Unidade**.
  - Dois experimentos para a apresentação: (1) três instâncias da API esgotando o limite do login (antes e depois); (2) o login da aplicação tentando `DROP TABLE` (antes: consegue; depois: `permission denied`).
- **Fora (fica para depois):**
  - **M1** (migrar na reativação): descartado na D13; risco aceito na seção 8.
  - **M5** (recriar o pool quando a conexão da **Empresa** muda), **M6** (reavaliar uma **Empresa** indisponível sem reiniciar), **M7** (autenticador fora do ar responde `500`) e os demais achados de severidade Média e Baixa: entram nas "correções" depois deste ciclo.
  - **Converter** os bancos de **Empresa** que já existem para o modelo de dois papéis. O `dev` é zerado e recriado (`docs/scripts/zerar-dev.sh`), porque não há dado de produção. Em produção, essa conversão seria uma tarefa própria (`REASSIGN OWNED`, `ALTER DEFAULT PRIVILEGES`).
  - PgBouncer (registrado como evolução no D16).
  - Forçar um **Check-in** caso a caso numa **Unidade lotada** com política "recusar": quem quer passar da **Capacidade** escolhe a política "permitir".
  - As telas (seção 9, "Impacto no front").

## 5. Requisitos

### Funcionais

- **RF-01 (M1):** fora do ciclo (D13): reativar não migra o banco.
- **RF-02 (M2):** o provisionamento cria, para cada **Empresa**, um papel **dono** (do banco e de todos os objetos) e um login **da aplicação**, que só lê e grava dados (D14, D15).
- **RF-03 (M2):** as migrations (provisionamento, subida e reativação) rodam como o dono; o pool das requisições usa o login da aplicação.
- **RF-04 (M3):** o `CONNECTION LIMIT` do login da aplicação é calculado a partir do número de instâncias da API, que é uma configuração (D16).
- **RF-05 (M3, M4):** o pool de uma **Empresa** sem uso por um tempo configurável é fechado e sai da memória; os pools compartilham uma thread de manutenção; a criação de um pool não trava as outras **Empresas** (D17).
- **RF-06:** o cadastro e a edição da **Unidade** (`POST /units` e `PUT /units/{id}`) exigem a **Capacidade** de carro e de moto e a **Política de lotação** (`overCapacityAllowed`). A consulta da **Unidade** devolve as duas.
- **RF-07:** o **Check-in** ocupa uma **Vaga** do tipo do veículo, e o **Checkout** a libera, na mesma transação da **Estadia** (D18, D19).
- **RF-08:** um endpoint de **Vagas** lista, para cada **Unidade** ao alcance de quem pede: id, nome, endereço, a **Política de lotação** e, por tipo, a **Capacidade**, a **Ocupação** e as **Vagas** disponíveis (D20).

### Regras de negócio

- **RN-01:** A **Capacidade** é um número inteiro, de zero para cima, para carro e para moto. É obrigatória no cadastro e na edição da **Unidade**. Zero significa que a **Unidade** não recebe aquele tipo (com a política "recusar").
- **RN-02:** A **Ocupação** de um tipo é o número de **Estadias** em aberto daquele tipo na **Unidade**. Sobe um no **Check-in**, desce um no **Checkout**, e nunca fica negativa.
- **RN-03:** Com a **Unidade lotada** num tipo, o **Check-in** desse tipo:
  - com a política **recusar** (o padrão de uma **Unidade** nova), responde `409 UNIT_FULL`;
  - com a política **permitir acima da Capacidade**, passa, e a **Ocupação** fica maior que a **Capacidade**.
- **RN-04:** A lotação é a **última** checagem do **Check-in**, depois do alcance, do Catálogo, da **Tabela de preços** e da placa em aberto: uma placa já em aberto responde `STAY_ALREADY_OPEN` mesmo com a **Unidade lotada**, porque é o erro mais específico.
- **RN-05:** Na edição da **Unidade**, a **Capacidade** de cada tipo só é validada se **mudou**: o mesmo valor de antes passa sempre (o `PUT` reenvia a **Unidade** inteira). Aumentar passa sempre. Diminuir para um valor **abaixo da Ocupação atual** responde `409` (ex.: 30 carros dentro, **Capacidade** nova 20). Diminuir até a **Ocupação** é permitido (zero **Vagas** disponíveis).
- **RN-06:** As **Vagas** disponíveis de um tipo são a **Capacidade** menos a **Ocupação**, e **nunca negativas**: com 43 carros numa **Capacidade** de 40, a resposta é `capacidade 40, ocupação 43, disponíveis 0`, junto com `overCapacityAllowed: true`. O front mostra o excedente a partir da própria **Ocupação**.
- **RN-07:** O endpoint de **Vagas** respeita o alcance: o **Operador** vê só as **Unidades** atribuídas a ele (RN-15 da análise 003); o **Gestor**, o **Consultor** e o **Admin** veem todas. Só o **Gestor** (e o **Admin**) mudam a **Capacidade** e a **Política de lotação**, como já acontece com a edição da **Unidade**.
- **RN-08:** fora do ciclo (D13): a garantia de que uma **Empresa** reativada volta com o banco atualizado fica para as correções.
- **RN-09:** O login que atende as requisições de uma **Empresa** não consegue mudar a estrutura do banco (criar, alterar ou apagar tabelas), nem o histórico de migrations, nem a `tenant_metadata` (D15).

### Não funcionais

- **Isolamento entre tenants:**
  - Os dois papéis continuam por **Empresa**: o login da aplicação de uma **Empresa** não conecta no banco de outra (`REVOKE CONNECT ... FROM PUBLIC` continua).
  - O cache de pools usa o slug como chave, como o mapa de hoje. Despejar o pool de uma **Empresa** nunca afeta o de outra.
  - A verificação de integridade continua na criação de cada pool, inclusive quando um pool despejado é recriado.
- **Segurança:**
  - Menor privilégio de verdade (ADR 0004): o papel dono não tem login (D14, opção A) ou tem uma credencial que o pool nunca usa (opção B).
  - Um teste confere no catálogo do Postgres (`information_schema.role_table_grants` / `has_table_privilege`) que o login da aplicação **não** tem `TRUNCATE`, `REFERENCES`, `TRIGGER` nem nenhum privilégio de dono, no mesmo espírito do `verifyNoPublicPrivileges`.
- **Logs e observabilidade:**
  - `INFO` ao criar e ao despejar um pool (com o slug e o motivo).
  - `INFO` nas migrations da reativação, com a **Empresa** no MDC, como na subida.
  - `UNIT_FULL` é um `409` comum (sem `WARN`).
  - O `too many connections for role` do experimento precisa aparecer no log como causa do `503`.
- **Desempenho:**
  - A leitura das **Vagas** é uma consulta só, sem N+1: as **Unidades** ao alcance com a linha de **Capacidade** de cada tipo (D18).
  - O **Check-in** e o **Checkout** do mesmo tipo de veículo na mesma **Unidade** passam a entrar em fila pela trava do contador (D19). São milissegundos por **Check-in**; um **Check-in** de moto não espera um de carro se as linhas forem separadas (D18, opção B).

## 6. Conceitos

**Papel (*role*) e login.** No PostgreSQL, usuário e grupo são a mesma coisa: um papel. Um papel com o atributo `LOGIN` pode abrir conexão (é o que se chama de "usuário"); um papel `NOLOGIN` só serve para ser dono de objetos ou para agrupar privilégios. Um papel pode ser **membro** de outro e, com `SET ROLE`, passar a agir como ele naquela conexão.

**Dono (*owner*).** Todo objeto (banco, tabela, sequência) tem um dono, e o dono pode tudo com ele: `ALTER`, `DROP`, `TRUNCATE`, conceder privilégios. É por isso que o M2 é grave: hoje o login das requisições é dono das tabelas, então uma injeção de SQL ou um bug consegue `DROP TABLE stay`. Os privilégios de dono não podem ser tirados com `REVOKE`; a única forma é o dono ser outro papel.

**DDL × DML.** DDL (*Data Definition Language*) muda a estrutura: `CREATE`, `ALTER`, `DROP`. DML (*Data Manipulation Language*) muda os dados: `SELECT`, `INSERT`, `UPDATE`, `DELETE`. A separação deste ciclo é exatamente essa: o dono faz DDL (as migrations), a aplicação faz DML.

**`GRANT` e privilégios padrão (`ALTER DEFAULT PRIVILEGES`).** Um `GRANT SELECT ON stay TO app` vale só para a tabela que já existe. Uma tabela criada amanhã por uma migration nasce sem privilégio para a aplicação, e a API responde `permission denied`. O `ALTER DEFAULT PRIVILEGES FOR ROLE dono IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO app` diz ao Postgres: "toda tabela que o **dono** criar daqui em diante já nasce com esses privilégios para a aplicação". Vale só para objetos futuros e só para os criados por aquele papel. Analogia: é a regra do condomínio "todo apartamento novo vem com a chave da portaria", em vez de entregar a chave apartamento por apartamento.

**Colunas *identity* e sequências.** As tabelas das **Empresas** usam `GENERATED BY DEFAULT AS IDENTITY`. Diferente do antigo `serial`, que exige `USAGE` na sequência para inserir, a coluna *identity* funciona só com o `INSERT` na tabela. Há um exemplo da EDB mostrando isso, mas não achei a regra dita com todas as letras na documentação oficial, então o experimento do plano confirma.

**O schema `public` no PostgreSQL 15+.** Desde a versão 15, o `public` pertence ao dono do banco (`pg_database_owner`) e o `PUBLIC` (todos os logins) não pode mais criar objetos nele. Com o banco tendo o papel dono como `OWNER`, o login da aplicação continua com `USAGE` no schema (enxerga as tabelas), mas não com `CREATE`.

**`CONNECTION LIMIT` × `max_connections` × pool.** São três limites em lugares diferentes:
- o **`max_connections`** é do servidor inteiro (100 por padrão), somando todas as **Empresas** e todas as instâncias;
- o **`CONNECTION LIMIT`** é de um papel, **no servidor**, somando todas as instâncias da API que usam aquele login;
- o **pool** (`maximumPoolSize`) é de uma instância da API.

Com N instâncias, cada uma pode abrir até 5 conexões de uma **Empresa**, então o login precisa aceitar `N × 5` mais uma folga. Hoje o limite é 10: com 2 instâncias ele já está cheio, e com 3 a terceira recebe `too many connections for role` (o M3).

**Dimensionamento de pool (*pool sizing*).** Mais conexões não significa mais velocidade: o banco tem um número limitado de núcleos e discos, e conexões demais disputam os mesmos recursos. A página "About Pool Sizing" do HikariCP mostra um caso em que reduzir o pool de mais de mil para 96 conexões deixou o sistema 50 vezes mais rápido. Por isso o pool por **Empresa** é pequeno (5) e a solução do M3 é ajustar o limite, não aumentar o pool.

**O *housekeeper* do Hikari.** Cada pool do Hikari tem uma thread de manutenção que, a cada 30 s, fecha as conexões paradas há mais que o `idleTimeout` e repõe o mínimo. Com um pool por **Empresa**, são N threads. O `HikariConfig#setScheduledExecutor` faz o pool usar um executor fornecido pela aplicação, em vez de criar o próprio, e o código do Hikari não desliga um executor que não criou: dá para compartilhar uma thread entre todos os pools.

**O que o `close()` do Hikari faz com uma conexão em uso.** Não espera: aborta (`abortActiveConnections`, no `HikariPool.shutdown`) e tenta por até 10 s até não sobrar nenhuma. Então fechar o pool de uma **Empresa** "ociosa" no meio de uma transação derruba essa transação. É o cuidado central do despejo (D17).

**Cache com despejo (*eviction*).** Um mapa que só cresce é um vazamento de memória lento. Um cache com despejo remove entradas por uma regra (ex.: `expireAfterAccess(10 min)`, "sem uso há 10 minutos") e avisa quem quiser (o *removal listener*), que é onde o pool é fechado. O Caffeine é a biblioteca de cache em memória mais usada em Java, e o Spring Boot gerencia a versão dele.

**Por que não fazer I/O dentro do `computeIfAbsent` (M4).** O javadoc do `ConcurrentHashMap` diz que, enquanto a função roda, outras atualizações no mapa podem ficar bloqueadas, e por isso ela deve ser "curta e simples". A trava é por trecho do mapa (*bin*): uma **Empresa** cujo pool demora 10 s para abrir pode segurar outras **Empresas** que caem no mesmo trecho. **Correção do que eu disse na entrevista:** o `Cache.get(chave, função)` comum do Caffeine tem a mesma garantia e o mesmo aviso, porque roda a função de forma atômica. Quem tira a criação de dentro da trava é o **`AsyncCache`**: ele guarda na hora um `CompletableFuture` (uma "promessa" do pool) e cria o pool fora da trava. Quem chega depois para a mesma **Empresa** espera a mesma promessa; as outras **Empresas** não esperam nada. É o padrão *memoizer*, do livro "Java Concurrency in Practice".

***Schema drift* e o ciclo de vida da migration (M1).** *Schema drift* é o banco estar numa versão diferente da que o código espera. Aqui ele acontece porque a migration roda em momentos específicos (provisionamento e subida), e uma **Empresa** que estava fora desses momentos (suspensa durante a subida) perde uma versão. A regra que fecha o buraco é: "toda porta de entrada para `ACTIVE` passa pelas migrations".

**Contador com trava (*counter with lock*).** O contador de **Ocupação** tem a mesma corrida de "consulta, depois grava" do ADR 0010: dois **Check-ins** leem "39 de 40", os dois gravam, e a **Unidade** fica com 41. As saídas são travar a linha do contador antes de ler (`SELECT ... FOR UPDATE`), ou fazer a conta e a checagem num `UPDATE` só, que o Postgres executa de forma atômica (D19).

**PgBouncer.** Um *pooler* que fica entre a API e o Postgres: muitas conexões de clientes viram poucas conexões reais, devolvidas ao fim de cada transação (modo *transaction*). É a saída de mercado quando `instâncias × Empresas × pool` passa do que o servidor aguenta. Fica como evolução.

## 7. Decisões

As decisões de escopo e de regra, fechadas na entrevista:

| | Decisão | Escolha do Gustavo |
|---|---|---|
| D1 | Escopo | M1, M2, M3 e a **Capacidade**, mais o M4, que mora no mesmo código do M3. M5, M6 e M7 ficam para as correções |
| D2 | Bancos de **Empresa** existentes (M2) | Não converter: zerar o `dev` e recriar. Recomendação era converter, como em produção |
| D3 | Número de instâncias (M3) | A API pode rodar com N instâncias, com N numa configuração; experimento com 3 instâncias, antes e depois. "Pensei que já tínhamos feito isso" |
| D4 | Termos | **Vaga**, **Capacidade**, **Ocupação**, **Unidade lotada**, no glossário |
| D5 | **Capacidade** por tipo | Sim, carro e moto separados, definidos pelo **Gestor** (RN-01). O Gustavo pediu "tabelas bem definidas" e a **Ocupação** atualizada a cada **Check-in** e **Checkout** |
| D6 | **Unidade lotada** | Decide a **Empresa**: a **Política de lotação** (recusar ou permitir acima da **Capacidade**), no cadastro da **Unidade**, pelo **Gestor**; uma **Unidade** nova começa com "recusar" (RN-03). Recomendação era recusar sempre |
| D7 | Nível da política | Por **Unidade**, junto com a **Capacidade** |
| D8 | Diminuir a **Capacidade** | Só sem deixar **Vagas** negativas; se o valor não mudou, não valida nada (RN-05). Recomendação era aceitar sempre |
| D9 | **Capacidade** obrigatória | Sim, no cadastro e na edição. Como o `dev` é zerado, a coluna nasce `NOT NULL` sem valor padrão (risco registrado na seção 8) |
| D10 | Excedente na resposta | `disponíveis` nunca negativo, com `overCapacityAllowed` junto (RN-06) |
| D11 | Contador de **Vagas** | Por **Unidade** ao alcance, com nome e endereço (RN-07, RF-08) |
| D12 | **Ocupação** guardada ou contada na hora | Preferência do Gustavo: guardada e atualizada a cada **Check-in** e **Checkout**, comparada com as alternativas na D18 e na D19 |

### D13: Como garantir que a Empresa reativada tem o banco atualizado (M1)?

O buraco: a migration roda no provisionamento e na subida, e a subida só migra as `ACTIVE`. Uma **Empresa** `SUSPENDED` durante a subida de uma versão nova volta `ACTIVE` sem as migrations dessa versão.

| Opção | Prós | Contras |
|---|---|---|
| A) **Migrar dentro da reativação**, antes de gravar `ACTIVE`: falhou, continua `SUSPENDED` e o **Admin** recebe `503 TENANT_UNAVAILABLE` | A garantia vale no momento exato em que importa; o **Admin** vê a falha na hora, em vez de ela só aparecer num log de subida; migra só quem volta | A reativação fica mais lenta (segundos, no pior caso); envolve dois bancos (migra o da **Empresa**, depois grava no autenticador). Se a gravação falhar depois da migration, sobra um banco migrado e suspenso, o que é inofensivo: a migration é idempotente |
| B) **Migrar na subida todas as Empresas provisionadas**, `ACTIVE` e `SUSPENDED` (as que têm senha) | Uma linha na consulta do runner; nenhuma mudança na reativação | A subida passa a migrar bancos que talvez nunca voltem; uma falha numa suspensa marca indisponível uma **Empresa** que nem atende; não cobre um banco restaurado de backup antigo enquanto suspenso |
| C) **Conferir a versão do banco ao abrir o pool** e recusar (`503`) se estiver atrás | Detecta qualquer *drift*, venha de onde vier (restore, migration manual) | Só detecta, não corrige: precisa de A ou B junto; mais uma consulta na criação do pool |

- **Recomendação:** **A**, porque fecha a regra "toda porta para `ACTIVE` passa pelas migrations" (as portas são o fim do provisionamento e a reativação) e mostra a falha a quem pode agir. A C fica como evolução de defesa em profundidade, no mesmo espírito da verificação de integridade.
- **Escolha do Gustavo:** **nenhuma, o M1 sai do ciclo.** "Se precisar algum dia, eu crio um endpoint para fazer isso."
- **Justificativa:** a reativação é rara e feita pelo **Admin**; o contorno de hoje é reiniciar a API depois de reativar (ela sobe `ACTIVE` e é migrada). O endpoint manual entra junto com o M6 ("reavaliar **Empresa**"), nas correções. Risco aceito na seção 8.

### D14: Como o Flyway age como dono, se o pool usa o login da aplicação (M2)?

Separar os papéis cria uma pergunta: quem conecta para rodar as migrations? Elas precisam criar tabelas **como o dono**, para que as tabelas novas sejam do dono e recebam os privilégios padrão (D15).

| Opção | Prós | Contras |
|---|---|---|
| A) **Dono sem login (`NOLOGIN`)**: o Flyway conecta como o `parking_provisioner` e assume o papel dono (`SET ROLE`), por um *callback* `afterConnect` do Flyway ou pelo parâmetro de conexão `options=-c role=...` do driver | Um segredo só por **Empresa** (o da aplicação); o dono não tem senha, então não há credencial de dono para vazar; o provisionador **já** recebe os papéis das **Empresas** com `SET TRUE` (T2.4b do plano 001); é o padrão de mercado ("um papel de grupo `NOLOGIN` dono dos objetos") | O provisionador passa a ser usado em toda subida e em toda reativação, e não "só no provisionamento", como o ADR 0004 diz: a credencial mais poderosa fica mais tempo em uso. O ADR 0004 precisa ser revisto. O `initSql` do Flyway (o jeito antigo) está obsoleto e sai na versão 13; o projeto usa a 11.14, então já vale usar o `afterConnect` |
| B) **Dono com login e senha própria**, cifrada no cadastro como a de hoje | O provisionador continua só no provisionamento (ADR 0004 intacto); as migrations da **Empresa** usam uma credencial só dela | Dois segredos por **Empresa** (nova coluna cifrada no autenticador); uma credencial de dono decifrada a cada subida; mais uma senha para girar no dia da rotação da chave |

- **Recomendação:** **A**. O ganho real do M2 é que o pool, exposto às requisições, não faz DDL, e isso as duas opções entregam. A A faz isso com menos segredos e sem nenhuma senha de dono, e reaproveita o `SET ROLE` que o provisionador já usa no `restrictConnect`. O custo (o provisionador em uso na subida) é aceitável porque a API já tem essa credencial carregada na memória hoje.
- **Escolha do Gustavo:** **A**.

### D15: Como o login da aplicação recebe os privilégios nas tabelas (M2)?

| Opção | Prós | Contras |
|---|---|---|
| A) **Privilégios padrão** (`ALTER DEFAULT PRIVILEGES FOR ROLE dono IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO app`), definidos no provisionamento, mais `REVOKE` explícito nas exceções: `flyway_schema_history` (nada) e `tenant_metadata` (só `SELECT`) | Toda tabela nova já nasce certa, sem lembrar de nada na migration; um ponto só, no provisionamento | Dá DML em **toda** tabela nova, inclusive numa que a aplicação deveria só ler; as exceções precisam de `REVOKE` explícito. Cuidado: a `flyway_schema_history` é criada pelo próprio Flyway como dono, e **herda** o privilégio padrão. Sem o `REVOKE`, a aplicação poderia apagar o histórico de migrations |
| B) **`GRANT` explícito em cada migration** (`GRANT SELECT, INSERT ON stay TO app`) | Privilégio fino por tabela (ex.: sem `DELETE` em `stay`, que nunca é apagada); tudo visível na própria migration | Fácil de esquecer numa tabela nova (vira `permission denied` → `500`, pego só no teste de integração); a migration precisa saber o nome do papel da aplicação, que muda por **Empresa** (um *placeholder* do Flyway resolve) |

- **Recomendação:** **A**, com os dois `REVOKE` e um teste que lê os privilégios no catálogo (RN-09). A B fica como refinamento, se um dia uma tabela tiver de ser só leitura para a aplicação.
- **Escolha do Gustavo:** **A**, com os `REVOKE`.
- **Justificativa:** "Num cenário com muitas coisas sensíveis, a B (privilégio fino por tabela) seria melhor; como é estudo de PDI, a A." Fica registrado o gatilho para trocar: tabelas que a aplicação deveria só ler, ou nunca apagar.

### D16: Como dimensionar as conexões para N instâncias (M3)?

| Opção | Prós | Contras |
|---|---|---|
| A) **`CONNECTION LIMIT` = N × pool + folga**, com N numa configuração (`myparking.tenancy.instances`); o provisionamento aplica, e a subida reaplica (`ALTER ROLE`) quando N muda | A regra fica explícita e testável; o pool continua em 5; a folga volta a existir de verdade | Mudar N exige reiniciar com a configuração nova; o total do servidor (`max_connections`) continua sendo o teto real, e a conta "**Empresas** × N × 5" pode passar dele (só não passa na prática porque os pools fecham as conexões paradas) |
| B) **Limite fixo, pool calculado**: o pool de cada instância é `(limite − folga) / N` | Nenhuma mudança no banco ao escalar | Com N grande, o pool fica com 1 ou 2 conexões e as requisições esperam; escalar a API diminui a capacidade de cada instância, o que é contraintuitivo |
| C) **PgBouncer** na frente do servidor das **Empresas** (modo *transaction*) | É a solução de mercado para muitas instâncias × muitos bancos; o limite deixa de depender de N | Mais um serviço no `docker-compose`; o modo *transaction* quebra recursos de sessão (`SET` de sessão, *advisory lock* do Flyway); muda o foco do ciclo |

- **Recomendação:** **A** neste ciclo e **C** registrada como evolução (seção 4). A A conserta a conta e ensina os três limites (seção 6); a C é o próximo passo de verdade quando o número de **Empresas** crescer.
- **Escolha do Gustavo:** **A**, com a C como evolução.

### D17: Como guardar, criar e despejar os pools (M3, M4)?

| Opção | Prós | Contras |
|---|---|---|
| A) **Caffeine `AsyncCache`** com `expireAfterAccess` (ex.: 10 min sem uso) e um *removal listener* que fecha o pool só se ele não tiver conexão em uso (`getActiveConnections() == 0`); se tiver, adia; mais um `ScheduledExecutorService` compartilhado entre os pools | Biblioteca de mercado, com a versão gerenciada pelo Spring Boot; resolve o M4 (a criação sai da trava) e o despejo do M3 de uma vez; quem chega junto para a mesma **Empresa** espera a mesma promessa | Uma dependência nova; o *listener* roda em outra thread, depois da remoção, então existe uma janela em que uma requisição pegou o pool um instante antes do despejo (risco na seção 8) |
| B) **Código próprio**: mapa de `CompletableFuture` (o *memoizer*) e uma varredura agendada que fecha os pools sem acesso e sem conexão em uso | Sem dependência; mostra o mecanismo por dentro | Reimplementa o que o Caffeine já faz e testa; mais código de concorrência nosso, que é onde moram os bugs difíceis |
| C) **Só o M4**: o *memoizer* sem despejo; os pools vivem até a API parar | O mínimo de mudança | Não resolve o M3: N **Empresas** acessadas = N pools e N threads para sempre (com o executor compartilhado, sobra só a memória) |

- **Recomendação:** **A**. O despejo só é seguro com a conferência das conexões em uso, porque o `close()` do Hikari aborta as que estão em uso (seção 6). O tempo do despejo (10 min) fica bem acima do `idleTimeout` de 2 min: quando o pool é despejado, ele normalmente já não tem nenhuma conexão aberta.
- **Escolha do Gustavo:** **A** (Caffeine `AsyncCache`).

### D18: Onde moram a Capacidade e a Ocupação?

| Opção | Prós | Contras |
|---|---|---|
| A) **Colunas na `unit`**: `car_capacity`, `car_occupancy`, `motorcycle_capacity`, `motorcycle_occupancy` | Leitura direta, sem junção; menos tabelas | Cada **Check-in** trava a linha da **Unidade** inteira: um **Check-in** de moto espera um de carro, e a edição do endereço disputa a mesma linha; um tipo novo de veículo vira mais duas colunas |
| B) **Tabela própria**, uma linha por **Unidade** e tipo: `unit_capacity (unit_id, vehicle_type, capacity, occupancy)`, com `CHECK (capacity >= 0 AND occupancy >= 0)` | A trava é por tipo: carro e moto não se esperam, e editar o endereço não disputa com o **Check-in**; um tipo novo é uma linha; é o "tabelas bem definidas" do Gustavo | Uma junção para ler; o cadastro da **Unidade** cria três linhas numa transação |

- **Recomendação:** **B**.
- **Escolha do Gustavo:** **B**.

### D19: Como a Ocupação é atualizada sem corrida?

O contador tem a corrida de "consulta, depois grava" (seção 6). Fica registrada também a alternativa que dispensa o contador.

| Opção | Prós | Contras |
|---|---|---|
| A) **`UPDATE` condicional**: `SET occupancy = occupancy + 1 WHERE ... AND (occupancy < capacity OR <política permite>)`; zero linhas = lotada | Um comando atômico; nenhuma leitura antes | A regra de negócio vai para o SQL e contorna o domínio: foi o motivo de o ADR 0010 recusar essa mesma opção no **Checkout** |
| B) **Trava pessimista e regra no domínio**: lê a linha com `FOR UPDATE` (o mesmo `PESSIMISTIC_WRITE` com `lock_timeout` do **Checkout**), o domínio decide (`ocupar(tipo)` recusa ou passa) e o *dirty checking* grava | Coerente com o **Checkout** (ADR 0010: "o domínio decide com o dado atual"); a mensagem de negócio sai do domínio | Uma leitura a mais; os **Check-ins** do mesmo tipo na mesma **Unidade** entram em fila (milissegundos), o que na prática também acontece na A, porque o `UPDATE` trava a linha até o *commit* |
| C) **Sem contador**: contar as **Estadias** em aberto na hora e travar a linha da **Unidade** antes de contar | Nunca diverge das **Estadias**: não existe dado duplicado | Não é a preferência do Gustavo (D12); a contagem cresce com o pátio; todos os **Check-ins** da **Unidade** entram em fila |

- **Recomendação:** **B**, mais um teste de invariante que compara a **Ocupação** com a contagem das **Estadias** em aberto depois de **Check-ins** e **Checkouts** simultâneos. Esse teste é o que prova que o contador não diverge.
- **Escolha do Gustavo:** **B**. "Regra no banco não existe": o banco só garante o que o service não consegue (as `CHECK` de não negativos), como no ADR 0010.

### D20: Onde a Ocupação aparece na API?

Na entrevista, a Q9 aceitou "a consulta da **Unidade** devolve a **Capacidade** e a **Ocupação**", e a Q15 pediu um endpoint de **Vagas** com nome e endereço. As duas se sobrepõem.

| Opção | Prós | Contras |
|---|---|---|
| A) **Endpoint próprio** (`GET /units/occupancy`) com o estado vivo; a `Unit` mostra só a configuração (**Capacidade** e **Política de lotação**) | Separa a configuração (muda raramente, o **Gestor** edita) do estado (muda a cada **Check-in**); a tela inicial atualiza só uma consulta leve | Dois lugares mostram a **Capacidade** |
| B) **Tudo no `GET /units`** e no `GET /units/{id}` | Um endpoint a menos | A lista de **Unidades** mistura cadastro e estado vivo; o front recarrega o cadastro inteiro para atualizar um contador |

- **Recomendação:** **A** (refina a Q9).
- **Escolha do Gustavo:** **A**.

## 8. Riscos

| Risco | Impacto | Mitigação |
|---|---|---|
| O despejo fecha um pool com uma transação em andamento | Alto: a transação é abortada (o `close()` do Hikari aborta conexões em uso) | O *listener* só fecha com `getActiveConnections() == 0`, senão adia (D17); despejo bem depois do `idleTimeout` |
| Uma requisição pega o pool um instante antes de ele ser despejado e fechado | Médio: `503` esporádico | Tentar de novo uma vez com um pool novo quando o pool já está fechado; teste com despejo forçado |
| Uma tabela nova sem privilégio para a aplicação | Alto: `500 permission denied` em produção | Privilégios padrão (D15, A); o teste de integração usa o login da aplicação, então uma tabela sem privilégio quebra o teste |
| A aplicação consegue alterar a `flyway_schema_history` ou a `tenant_metadata` | Alto: apagaria o histórico de migrations ou burlaria a verificação de integridade | `REVOKE` explícito (D15) e o teste do catálogo (RN-09) |
| O provisionador fica mais tempo em uso (D14, A) | Médio: credencial poderosa mais exposta | É a mesma credencial já carregada na API; revisão do ADR 0004; evolução: tirar o provisionamento e as migrations da API |
| **Empresa** reativada depois de uma subida fica com o banco atrás (M1, fora do ciclo) | Alto quando acontece: `500` nas consultas que usam a coluna nova | Risco aceito (D13): reiniciar a API depois de reativar; endpoint manual de migração junto com o M6, nas correções |
| O contador de **Ocupação** diverge das **Estadias** | Alto: **Unidade** "lotada" com **Vagas** livres, ou o contrário | Mesma transação para a **Estadia** e o contador; `CHECK (occupancy >= 0)`; teste de invariante (D19) |
| *Deadlock* entre **Check-in** e **Checkout** da mesma placa (um trava o contador e espera a **Estadia**, o outro o contrário) | Baixo: o Postgres detecta e aborta uma das duas (`40P01`) | A checagem da placa em aberto vem antes da trava do contador e responde `409` antes; ordem fixa das travas documentada no plano |
| Migration com coluna `NOT NULL` sem padrão numa tabela com linhas | Alto em produção: a migration falha e a **Empresa** fica indisponível | Aceito: o `dev` é zerado (D2, D9). Em produção, seria `ADD COLUMN` nula, preenchimento e só então `SET NOT NULL` (*expand and contract*, análise 001) |
| `max_connections` do servidor estoura com muitas **Empresas** e instâncias | Alto: novas conexões recusadas | Pools pequenos e sem conexões paradas (já existe); PgBouncer como evolução (D16) |
| Zerar o `dev` apaga dados de demonstração preparados para a apresentação | Médio | O `zerar-dev.sh` recria as **Empresas** de demonstração; combinar o momento com o ciclo do front |

## 9. Impacto no front

Registrado para o plano do front (sem mexer no plano 004 agora). Contrato final, como o backend ficou no plano 005:

- **Cadastro e edição da Unidade** (`POST /units`, `PUT /units/{id}`), **quebra o front de hoje**: o corpo passa a exigir `"capacity": {"car": 0..9999, "motorcycle": 0..9999}`; sem ele, `400` ("Capacidade é obrigatória"). `"overCapacityAllowed"` é opcional (ausente = `false`, recusar). A resposta (e o `GET /units` e `GET /units/{id}`) traz `capacity` e `overCapacityAllowed`.
  - Diminuir abaixo da **Ocupação**: `409 CAPACITY_BELOW_OCCUPANCY` ("A Capacidade para carros não pode ser 6: há 7 Vagas ocupadas.").
- **Tela inicial:** `GET /units/occupancy`, todos os **Perfis** (o **Operador** só vê as **Unidades** dele):
  `[{"id":1,"name":"Centro","address":"Rua XV, 100","overCapacityAllowed":true,"car":{"capacity":40,"occupancy":43,"available":0},"motorcycle":{"capacity":10,"occupancy":2,"available":8}}]`.
  "Lotada" quando `available == 0`; o excedente é `occupancy - capacity` quando positivo.
- **Check-in:** `409 UNIT_FULL` ("A Unidade está lotada para carros: 40 de 40 Vagas ocupadas."); `409 UNIT_BUSY` (raro: trava ocupada por mais de 3 s, tentar de novo).

## 10. Perguntas em aberto

- Nenhuma. As quatro do rascunho foram fechadas na revisão pela recomendação: **Capacidade** máxima de 9.999 por tipo; código `CAPACITY_BELOW_OCCUPANCY`; N = 1 no `dev` (3 no experimento), despejo depois de 10 min sem uso e folga de 2 conexões; papéis `parking_<slug>_owner` e `parking_<slug>_app`.

## 11. Referências

**PostgreSQL**
- [PostgreSQL 17: ALTER DEFAULT PRIVILEGES](https://www.postgresql.org/docs/17/sql-alterdefaultprivileges.html)
- [PostgreSQL 17: Privileges](https://www.postgresql.org/docs/17/ddl-priv.html)
- [PostgreSQL 17: CREATE ROLE (`CONNECTION LIMIT`, `NOLOGIN`)](https://www.postgresql.org/docs/17/sql-createrole.html)
- [PostgreSQL 17: Identity Columns](https://www.postgresql.org/docs/17/ddl-identity-columns.html)
- [PostgreSQL 15: notas da versão (o schema `public` e o `pg_database_owner`)](https://www.postgresql.org/docs/15/release-15.html)
- [PostgreSQL 17: Explicit Locking](https://www.postgresql.org/docs/17/explicit-locking.html)
- [EDB: PostgreSQL 10 identity columns explained](https://www.enterprisedb.com/blog/postgresql-10-identity-columns-explained)
- [Redgate Simple Talk: A Template for Managing Database Privileges](https://red-gate.com/simple-talk/databases/postgresql/postgresql-basics-a-template-for-managing-database-privileges/)

**Flyway**
- [Flyway: Init SQL (obsoleto, use o `afterConnect`)](https://documentation.red-gate.com/fd/init-sql-224919686.html)
- [Flyway: notas da versão do engine (o `SET ROLE` no `afterConnect`)](https://documentation.red-gate.com/flyway/release-notes-and-older-versions/release-notes-for-flyway-engine)

**HikariCP, Caffeine e Java**
- [HikariCP: About Pool Sizing](https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing)
- [HikariCP: `HikariPool.java` (`shutdown`, `abortActiveConnections`, executor de manutenção)](https://github.com/brettwooldridge/HikariCP/blob/dev/src/main/java/com/zaxxer/hikari/pool/HikariPool.java)
- [HikariCP: javadoc do `HikariConfig` (`setScheduledExecutor`)](https://javadoc.io/static/com.zaxxer/HikariCP/4.0.0/com/zaxxer/hikari/HikariConfig.html)
- [Caffeine: Population (`get` atômico, `AsyncCache`)](https://github.com/ben-manes/caffeine/wiki/Population)
- [Java 21: `ConcurrentHashMap.computeIfAbsent`](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/concurrent/ConcurrentHashMap.html#computeIfAbsent(K,java.util.function.Function))

**Conexões em escala**
- [PgBouncer: configuração (`pool_mode`, `default_pool_size`)](https://www.pgbouncer.org/config)

## 12. Revisão

Revisada em 2026-12-15.

| Item | Resultado |
|---|---|
| Objetivo e escopo | OK. O M1 saiu (D13), com risco aceito |
| Regras de negócio | Atenção, resolvida: a edição da **Capacidade** corre com o **Check-in** (lê a **Ocupação** enquanto outro a sobe); a edição trava as mesmas linhas de `unit_capacity` (ADR 0023) |
| Isolamento entre tenants | OK: a chave do cache é o slug, e a verificação de integridade roda em todo pool recriado |
| Segurança | **Problema 1, resolvido (Q26):** o Postgres confere o `CONNECT` de quem **abre** a conexão, antes do `SET ROLE`; o provisionador, sem `CONNECT` nos bancos das **Empresas** (T2.4b), não conseguiria rodar as migrations nem os privilégios padrão da D14-A. O Gustavo escolheu conceder `CONNECT` ao provisionador (ele conecta, mas não enxerga dados sem `SET ROLE`) em vez de voltar à D14-B. **Problema 2, corrigido:** `parking_<slug>_owner` (45 + 6) não cabia na regex `^parking_[a-z0-9_]{1,50}$`, calculada para `_user`; a regex passa a `{1,51}` (nomes de até 59 caracteres, abaixo dos 63 do Postgres) |
| Logs e observabilidade | OK |
| Decisões | Atenção, resolvida: a ordem do provisionamento importa (os privilégios padrão valem por banco e só para objetos futuros: antes da primeira migration; o `REVOKE` da `flyway_schema_history`, depois). A subida reaplica o `CONNECTION LIMIT` em **todas** as **Empresas** provisionadas, inclusive as suspensas. A `CompletionException` do `AsyncCache` precisa ser desembrulhada para continuar saindo `503` |
| Consistência | OK, depois de tirar o M1 dos requisitos e riscos |
| Aprendizado | OK: os conceitos dos focos 1 e 2 (papéis, privilégios, pool, cache com despejo, o `close()` do Hikari) estão na seção 6 |

**Onde o código vai (Q27):** numa branch a partir do `main` (`feature/005-robustez-e-capacidade`), com PR normal, depois do merge dos PRs #6 e #7.
