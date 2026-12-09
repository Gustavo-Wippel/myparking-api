# Análise 001: Multi-tenant (banco por Empresa)

- **Status:** aprovada
- **Data:** 2026-12-03 (revisada em 2026-12-03)
- **ADRs relacionados:** [0001](../decisoes/0001-banco-por-empresa.md), [0002](../decisoes/0002-roteamento-sem-fallback.md), [0003](../decisoes/0003-identificacao-da-empresa-e-nome-do-banco.md), [0004](../decisoes/0004-menor-privilegio-nos-bancos.md), [0005](../decisoes/0005-respostas-de-erro-de-empresa.md), [0006](../decisoes/0006-ciclo-de-vida-da-empresa.md)
- **Glossário:** [GLOSSARY.md](../../GLOSSARY.md)

## 1. Objetivo

O MyParking é um SaaS: várias **Empresas** (estacionamentos) usam a mesma API, mas os dados de uma nunca podem ser vistos por outra.
Esta feature cria a base para isso: cada **Empresa** tem o próprio banco, e cada requisição é direcionada automaticamente ao banco certo. Também entra aqui o cadastro de novas **Empresas** com a criação automática do banco delas.

## 2. O que o Gustavo quer aprender

Ao final do ciclo, o Gustavo deve saber explicar e demonstrar:

1. Os três modelos de multi-tenant (banco, schema ou coluna por tenant) e por que escolhemos banco por **Empresa**.
2. Como uma requisição chega ao banco certo (`ThreadLocal` e roteamento de `DataSource`).
3. Pool de conexões por **Empresa** e o custo disso.
4. Migrations aplicadas em vários bancos.
5. Uma prova de isolamento: uma requisição da **Empresa** A nunca enxerga dados da B.

## 3. Estado atual

**Já existe:**
- `docker-compose.yml` com dois servidores PostgreSQL 17:
  - `postgres-auth` (porta 5432): banco `autenticador`, superusuário `auth_admin`.
  - `postgres-tenants` (porta 5433): bancos `tenant_demo_a` e `tenant_demo_b`, criados por script de inicialização, superusuário `tenants_admin`.
- `application.yaml` apontando o `DataSource` padrão para o `autenticador`, com o superusuário.
- `spring-boot-starter-jdbc` (com HikariCP) e o driver do PostgreSQL. Endpoint de teste `/database-test` usando `JdbcTemplate`.
- Classes de domínio ainda vazias (`Brand`, `Vehicle`, `ParkingSession`) e `ParkingController` com o check-in em esboço.

**Falta:**
- Spring Data JPA (decidido, ainda não adicionado ao `pom.xml`).
- Ferramenta de migrations. Hoje não existe nenhuma tabela.
- Cadastro de **Empresas**, provisionamento, identificação da **Empresa** na requisição e roteamento.
- Tratamento de erros padronizado (há um TODO no `ParkingController`).

**Precisa mudar (decidido na revisão):**
- O script de inicialização do `postgres-tenants` deixa de criar `tenant_demo_a` e `tenant_demo_b` e passa a criar o usuário `parking_provisioner` ([0004](../decisoes/0004-menor-privilegio-nos-bancos.md)).
- O `postgres-auth` ganha um script que cria o `parking_auth_app` como dono do banco `autenticador`. A API deixa de usar os superusuários.

## 4. Escopo

**Dentro deste ciclo, nesta ordem de construção:**
1. **Infraestrutura base:** JPA, Flyway e erros padronizados com `ProblemDetail`.
2. **Provisionamento:** o cadastro de uma **Empresa** cria o usuário e o banco dela e aplica as migrations. As **Empresas** de demonstração (`demo-a`, `demo-b`) são criadas pelo mesmo fluxo, por um inicializador do perfil `dev`.
3. **Roteamento:** identificação da **Empresa** (header provisório), roteamento, pools sob demanda e cache de status.
4. **Ciclo de vida:** suspensão, reativação, reprocessamento e histórico de status.
5. **Operação:** logs com a **Empresa** e o `requestId`, e o health check.
6. **Prova de isolamento:** o teste com Testcontainers.

(A ordem detalhada é responsabilidade do `/planejar`. A decisão aqui é que **o provisionamento vem antes do roteamento**: o Gustavo quis padronizar a criação das **Empresas** primeiro, para tudo o mais usar o mesmo fluxo. Isso substitui a ideia inicial do provisionamento como última fase.)

**Fora deste ciclo (com as regras já combinadas, para os próximos ciclos):**
- **Ciclo de autenticação:** login, JWT, **Usuários**, **Vínculos** e **Perfis**. Regras já definidas:
  - Cada **Usuário** tem **Vínculo** com uma única **Empresa**, exceto o **Consultor**, que pode ter vários.
  - O **Vínculo** de um **Consultor** só é concedido e revogado pelo **Gestor** da **Empresa**.
  - O **Consultor** só tem acesso de leitura ("por enquanto").
  - O **Gestor** acessa todas as **Unidades**; o **Operador**, só as atribuídas a ele; o **Consultor**, todas, só para leitura.
  - O autenticador guarda **Usuário**, **Empresa** e **Vínculo** (quem é e em qual **Empresa**). O banco da **Empresa** guarda as **Unidades** e a atribuição **Operador**↔**Unidade** (o que pode fazer lá dentro).
  - O **Admin da plataforma** não acessa dados operacionais das **Empresas**.
  - A validação do token a cada requisição, com expiração curta, refresh token e revogação, levantada pelo Gustavo.
  - Registrar **quem** fez cada mudança de status de **Empresa** (hoje só se registram a data e o motivo).
- **Ciclo de check-in e checkout:** **Unidades**, **Clientes**, veículos e sessões de estacionamento.
- Relatórios que cruzam **Empresas**: não serão feitos (RN-01).
- Acesso de suporte do **Admin da plataforma** com consentimento da **Empresa**.
- Exclusão definitiva de **Empresa** (direito de eliminação da LGPD).
- **Evoluções futuras registradas:**
  - Escolha automática do servidor de uma **Empresa** nova, quando houver vários servidores. O cadastro já guarda host, porta e banco por **Empresa** para permitir isso.
  - Provisionamento num serviço separado da API, para tirar dela a credencial do provisionador.
  - Endpoint para rodar migrations sob demanda (ideia do Gustavo; corresponde à opção C da D8).
  - Rotação da chave de criptografia das senhas.
  - Migrations compatíveis com a versão anterior do código, para atualizações graduais (*rolling deploy*).

## 5. Requisitos

### Funcionais
- **RF-01:** Manter no autenticador o cadastro de **Empresas**, com dados cadastrais, status, host, porta, banco e credencial (criptografada) de cada uma.
- **RF-02:** Identificar a **Empresa** de cada requisição que acessa dados operacionais.
- **RF-03:** Direcionar cada requisição ao banco da **Empresa** identificada.
- **RF-04:** Criar e atualizar a estrutura de tabelas do autenticador e de todos os bancos de **Empresas** por migrations versionadas.
- **RF-05:** O **Admin da plataforma** cadastra uma **Empresa** e o sistema cria o usuário e o banco dela, aplica as migrations e a deixa disponível. As **Empresas** novas são criadas no servidor configurado no `application.yaml`.
- **RF-06:** O **Admin da plataforma** suspende, reativa e reprocessa **Empresas**.
- **RF-07:** As rotas da plataforma (gestão de **Empresas**) usam apenas o autenticador e não exigem uma **Empresa**.
- **RF-08:** Expor um health check (liveness e readiness) para o load balancer, baseado no autenticador. A saúde dos bancos das **Empresas** aparece como informação, sem afetar a readiness.
- **RF-09:** Registrar o histórico de mudanças de status de cada **Empresa** (status anterior, novo, data e motivo).
- **RF-10:** No perfil `dev`, criar as **Empresas** de demonstração pelo fluxo de provisionamento ao iniciar a API, só se ainda não existirem.

### Regras de negócio
- **RN-01:** Toda requisição a dados operacionais opera em exatamente uma **Empresa**.
- **RN-02:** Requisições de uma **Empresa suspensa** são recusadas com uma mensagem clara, e os dados dela são preservados.
- **RN-03:** Requisições para uma **Empresa** inexistente são recusadas sem revelar quais **Empresas** existem.
- **RN-04:** Somente o **Admin da plataforma** cadastra, suspende, reativa e reprocessa **Empresas**.
- **RN-05:** O **Admin da plataforma** não acessa dados operacionais das **Empresas**.
- **RN-06:** Uma **Empresa** nova só fica disponível depois que o banco dela estiver criado e com todas as migrations aplicadas.
- **RN-07:** Uma **Empresa** reativada volta a ter acesso aos mesmos dados que tinha antes da suspensão.
- **RN-08:** Nenhum dado de uma **Empresa** pode ser lido ou gravado por uma requisição de outra **Empresa**.
- **RN-09:** Somente uma **Empresa** `ACTIVE` atende requisições. As mudanças de status seguem o ciclo de vida da [0006](../decisoes/0006-ciclo-de-vida-da-empresa.md); qualquer outra transição é recusada.
- **RN-10:** Duas alterações simultâneas na mesma **Empresa** não podem sobrescrever uma à outra em silêncio. A segunda é recusada.
- **RN-11:** O CNPJ de uma **Empresa** é obrigatório, válido (dígito verificador) e único entre todas as **Empresas**. Aceita os dois formatos: o numérico e o **alfanumérico** (emitido pela Receita desde 31/07/2026: 12 caracteres `A-Z0-9` e 2 dígitos verificadores numéricos, calculados com o valor ASCII − 48 de cada caractere). É guardado sem máscara e em maiúsculas. *(Atualizado em 2026-12-04, durante a T1.2.)*
- **RN-12:** O slug de uma **Empresa** é único e imutável. O nome de exibição pode ser alterado.
- **RN-13:** Toda suspensão exige um motivo.

### Não funcionais
- **Isolamento entre Empresas:**
  - O identificador vindo da requisição é só uma **chave de busca** no cadastro de **Empresas**. Ele nunca é usado para montar uma URL de conexão.
  - *Fail closed*: sem **Empresa** identificada, a requisição é recusada. Nunca existe um banco "padrão" de fallback ([0002](../decisoes/0002-roteamento-sem-fallback.md)).
  - O contexto da **Empresa** é limpo ao fim de toda requisição, com sucesso ou com erro.
  - No PostgreSQL, todo banco de **Empresa** tem o `CONNECT` revogado de `PUBLIC`; só o usuário da própria **Empresa** se conecta ([0004](../decisoes/0004-menor-privilegio-nos-bancos.md)).
- **Segurança:**
  - Menor privilégio em todos os acessos: a API nunca usa um superusuário. Ela usa `parking_auth_app` no autenticador, `parking_<slug>_user` em cada **Empresa** e `parking_provisioner` (`CREATEDB` + `CREATEROLE`, sem `SUPERUSER`) só no provisionamento ([0004](../decisoes/0004-menor-privilegio-nos-bancos.md)).
  - As senhas das **Empresas** ficam criptografadas com AES-GCM; a chave, a senha do provisionador e a chave da plataforma ficam em variáveis de ambiente. Nenhuma senha aparece em log.
  - Os endpoints da plataforma exigem a chave provisória `X-Platform-Key` (D12).
  - Nomes usados em comandos SQL que não aceitam parâmetros (`CREATE DATABASE`, `CREATE ROLE`) são validados por `^parking_[a-z0-9_]{1,50}$` antes da execução ([0003](../decisoes/0003-identificacao-da-empresa-e-nome-do-banco.md)).
  - ~~O cache de **Empresas** tem tamanho máximo e nunca guarda slugs inexistentes~~ (sem cache desde a T3.2, ver D10). Um slug fora do formato é recusado antes de qualquer consulta.
- **Logs e observabilidade:**
  - Toda linha de log de uma requisição traz a **Empresa** e o `requestId` (D14).
  - O `requestId` vem do header `X-Request-ID` quando ele é recebido e é válido; caso contrário, é gerado um UUID. Ele volta no header da resposta e no corpo dos erros.
  - Cada mudança de status de **Empresa** gera uma linha de log de auditoria, além do histórico (RF-09).
  - O resultado das migrations é registrado por **Empresa** (sucesso, falha, versão).
  - O pool de cada **Empresa** tem um nome próprio, para as métricas do HikariCP serem identificáveis.
- **Desempenho:**
  - Cada **Empresa** tem um pool pequeno, criado sob demanda, que fecha as conexões ociosas. O PostgreSQL aceita 100 conexões por servidor por padrão (`max_connections`), e esse total é dividido entre todas as **Empresas**.
  - ~~A situação de cada **Empresa** fica num cache Caffeine de 1 minuto~~: consultada no autenticador a cada requisição desde a T3.2 (D10 revista).

## 6. Conceitos

**Multi-tenancy (multilocação).** Uma única aplicação atende vários clientes (tenants), mantendo os dados de cada um separados. É como um prédio de apartamentos: a estrutura (a API) é compartilhada, mas cada apartamento (a **Empresa**) tem a sua chave. Existem três modelos principais:

| Modelo | Analogia | Isolamento | Custo operacional |
|---|---|---|---|
| Banco por tenant (*database per tenant*), o nosso | Cada um com a própria casa | Máximo | Alto: N bancos, N pools, N migrations |
| Schema por tenant (*schema per tenant*) | Apartamentos no mesmo prédio | Médio | Médio |
| Coluna `tenant_id` (*shared schema*) | Todos no mesmo salão, com crachá | Depende de nunca esquecer o filtro `WHERE` | Baixo |

**`DataSource`.** É a interface do Java que representa "um lugar de onde tirar conexões com o banco". O Hibernate não abre conexões sozinho: ele sempre pede uma a um `DataSource`.

**Pool de conexões (*connection pool*), HikariCP.** Abrir uma conexão com o PostgreSQL é caro (rede, autenticação, criação de processo no servidor). Um pool mantém algumas conexões abertas e as empresta e recebe de volta. O HikariCP é o pool padrão do Spring Boot. No nosso modelo, cada **Empresa** tem o próprio pool. Com 50 **Empresas** e 10 conexões cada, seriam 500 conexões, bem acima do limite padrão de 100 do PostgreSQL. Por isso os pools precisam ser pequenos e fechar o que fica ocioso. O guia oficial do HikariCP defende pools bem menores do que se imagina.

**`ThreadLocal`.** É uma variável em que cada thread enxerga o próprio valor. O Tomcat atende cada requisição em uma thread, então um `ThreadLocal` guarda "qual **Empresa** está sendo atendida" sem precisar passar isso como parâmetro por todos os métodos. **Perigo:** o Tomcat reaproveita as threads (thread pool). Se o valor não for limpo no fim da requisição, a próxima requisição que cair naquela thread herda a **Empresa** anterior. Esse é o vazamento de dados clássico entre tenants. Também por isso, um código que roda em outra thread (`@Async`, por exemplo) não enxerga o valor.

**Roteamento de `DataSource` (padrão Proxy).** Entregamos ao Hibernate um `DataSource` que, a cada pedido de conexão, olha o `ThreadLocal` e repassa o pedido ao pool da **Empresa** certa. O Hibernate acha que fala com um único banco. O Spring oferece isso pronto na classe `AbstractRoutingDataSource`: basta implementar o método `determineCurrentLookupKey()`.

**Duas unidades de persistência (*persistence units*).** O autenticador e as **Empresas** são bancos diferentes com tabelas diferentes. Por isso haverá dois `EntityManagerFactory` (a "fábrica" de sessões do JPA): um fixo no autenticador e outro roteado para as **Empresas**, cada um enxergando só as entidades do seu pacote.

**Migrations (Flyway).** São scripts versionados (`V1__criar_tabelas.sql`, `V2__...`) que evoluem o banco. A ferramenta guarda em uma tabela de histórico (`flyway_schema_history`) quais scripts já rodaram em cada banco, e então aplica só os novos. Com banco por **Empresa**, o mesmo conjunto de scripts precisa rodar em N bancos. Se duas instâncias da API subirem ao mesmo tempo, o Flyway usa um ***advisory lock*** do PostgreSQL (uma trava controlada pela aplicação) para que só uma migre cada banco.

**Migrations compatíveis com a versão anterior (*expand and contract*).** Numa atualização gradual (*rolling deploy*), instâncias antigas e novas da API rodam juntas sobre o mesmo banco já migrado. Por isso uma migration não pode, por exemplo, renomear uma coluna de uma vez: primeiro adiciona a nova (*expand*), depois o código passa a usá-la, e só numa versão seguinte a antiga é removida (*contract*). Fica como conceito; não será exercitado neste ciclo.

**Provisionamento (*provisioning*).** É o processo automático de preparar um tenant novo: criar o usuário, criar o banco, aplicar as migrations e registrar a **Empresa** no cadastro. Ele precisa ser **idempotente** (repetível sem efeitos colaterais): o PostgreSQL não tem `IF NOT EXISTS` para `CREATE DATABASE` e `CREATE ROLE`, e o `CREATE DATABASE` não roda dentro de transação. Por isso cada passo consulta o catálogo (`pg_database`, `pg_roles`) antes de agir.

**Atributos de usuário no PostgreSQL.** `SUPERUSER` ignora todas as permissões. `CREATEDB` permite criar bancos. `CREATEROLE` permite criar usuários e, a partir do PostgreSQL 16, gerenciar **somente** os que o próprio usuário criou. Assim, o provisionador cria bancos e usuários sem ser superusuário.

**Privilégios padrão de `PUBLIC`.** `PUBLIC` significa "todos os usuários". Por padrão, todo banco novo concede `CONNECT` e `TEMPORARY` a `PUBLIC`. Sem um `REVOKE`, o usuário de uma **Empresa** conseguiria se conectar ao banco de outra.

**AES-GCM.** É um algoritmo de criptografia simétrica (a mesma chave cifra e decifra) com autenticação: além de esconder a senha, ele detecta se o texto cifrado foi adulterado. Cada criptografia usa um *nonce* (número usado uma única vez) aleatório, guardado junto com o texto cifrado. Reutilizar um *nonce* com a mesma chave quebra a segurança do algoritmo.

**`ProblemDetail` (RFC 9457).** É o formato padrão para corpos de erro em APIs HTTP: `type`, `title`, `status`, `detail` e `instance`, mais campos próprios (como o nosso `code` e o `requestId`). O Spring o suporta nativamente.

**MDC (*Mapped Diagnostic Context*).** Um "post-it" do sistema de logs, preso à thread. O que for colocado nele (por exemplo `tenant=demo-a`) aparece automaticamente em todas as linhas de log daquela requisição.

**Correlation id (`X-Request-ID`).** Um identificador que acompanha a requisição por todos os sistemas (load balancer, API, logs). Se cada sistema gerasse o próprio id, não daria para cruzar os logs.

**Cache limitado (Caffeine).** Um cache em memória com tamanho máximo, que descarta as entradas menos usadas quando enche. Sem limite, um atacante poderia encher a memória com chaves aleatórias.

**Liveness e readiness.** São dois tipos de health check. A *liveness* responde "o processo está vivo?"; se não estiver, o orquestrador reinicia a aplicação. A *readiness* responde "posso receber tráfego agora?"; se não puder, o load balancer para de enviar requisições, mas não reinicia nada. O Spring Boot Actuator oferece as duas.

**Travamento otimista (*optimistic locking*).** Cada registro tem um número de versão (`@Version` no JPA). Ao gravar, o Hibernate executa `UPDATE ... WHERE id = ? AND version = ?`. Se outra requisição já gravou antes, a versão mudou, nenhuma linha é atualizada e o Hibernate lança uma exceção. "Otimista" porque não trava nada de antemão: presume que o conflito é raro e só o detecta na hora de gravar. O oposto, o travamento pessimista, trava a linha (`SELECT ... FOR UPDATE`) durante toda a operação.

**Condição de corrida (*race condition*).** Quando o resultado depende da ordem em que duas operações simultâneas terminam. No nosso caso, uma suspensão no meio do provisionamento poderia ser sobrescrita pelo `ACTIVE` gravado no final.

**Testcontainers.** Biblioteca que, durante os testes, sobe containers Docker de verdade (ex.: PostgreSQL) e os descarta no fim. O teste roda contra o mesmo banco da produção, não contra um banco em memória.

**Fail closed (falhar fechado).** Diante de uma dúvida, negar o acesso. O oposto, *fail open*, seria "não sei qual **Empresa** é, então uso o banco padrão", e é assim que acontecem os vazamentos.

## 7. Decisões

As decisões que atendem aos critérios de ADR (difíceis de reverter, surpreendentes sem contexto e resultado de um trade-off real) estão registradas em `docs/decisoes/`. As demais ficam registradas só aqui.

### D1: Como a API acessa o banco?
- **Escolha do Gustavo:** Spring Data JPA (Hibernate), em vez de JDBC puro (`JdbcTemplate`).
- **Justificativa:** é o padrão de mercado, aparece muito em entrevistas (N+1, lazy loading) e tem suporte a multi-tenant.
- Sem ADR: é o caminho óbvio num projeto Spring.

### D2: Que nome a **Empresa** recebe no código?
- **Escolha do Gustavo:** `Tenant` em todo o código (em vez de `Company` no domínio e "tenant" na infraestrutura, que daria dois nomes para o mesmo conceito).
- Registrado no [GLOSSARY.md](../../GLOSSARY.md).

### D3: Como a **Empresa** é identificada e como se chama o banco dela?
- **Escolha do Gustavo:** UUID + slug único e imutável; CNPJ obrigatório, válido e único como atributo; banco `parking_<slug>` e usuário `parking_<slug>_user`, validados e imutáveis.
- **ADR:** [0003](../decisoes/0003-identificacao-da-empresa-e-nome-do-banco.md).

### D4: Qual mecanismo de roteamento usar?
- **Escolha do Gustavo:** `AbstractRoutingDataSource` sem fallback; o health check usa o autenticador.
- **ADR:** [0002](../decisoes/0002-roteamento-sem-fallback.md), que também registra a discussão sobre o banco neutro de fallback.

### D5: De onde vem a **Empresa** neste ciclo, antes da autenticação existir?
| Opção | Prós | Contras |
|---|---|---|
| A) Header `X-Tenant-ID`, ativo só no perfil `dev` | Fácil de testar; desaparece fora do `dev` | Forjável, por isso nunca pode chegar à produção |
| B) Na URL: `/tenants/{slug}/...` | Explícito | Muda todas as rotas, e teríamos de desfazer no ciclo de autenticação |
| C) JWT simplificado, sem login | Já no formato final | Mistura dois ciclos e exige assinatura e chaves agora |

- **Escolha do Gustavo:** A, header `X-Tenant-ID` (com o slug) só no perfil `dev`. No ciclo de autenticação, ele dá lugar ao JWT.
- Sem ADR: é temporário e fácil de reverter.

### D6: Quando criar o pool de cada **Empresa**?
| Opção | Prós | Contras |
|---|---|---|
| A) Na inicialização, para todas | Simples; um erro de conexão aparece cedo | A inicialização fica lenta e consome conexões de **Empresas** que nem estão sendo usadas; **Empresas** novas exigem atualizar o mapa |
| B) Sob demanda, no primeiro acesso, com cache | Só abre o que é usado; **Empresas** novas funcionam sem reiniciar | O primeiro acesso de cada **Empresa** é mais lento; exige cuidado com concorrência |

- **Escolha do Gustavo:** B, sob demanda e em cache; o pool é fechado e removido na suspensão.
- Sem ADR: é fácil de reverter.
- **Revisto na T3.2 (2026-12-09):** o Gustavo trocou para **A**, sem cache: "não faz sentido agora". A consulta é uma só, pelo índice único do slug, buscando só id, slug e status; a suspensão vale na hora em todas as instâncias. Se a medição um dia mostrar gargalo no autenticador, o cache entra no `TenantRegistry`, sem mudar quem o usa.

### D7: Qual ferramenta de migrations usar?
| Opção | Prós | Contras |
|---|---|---|
| A) Flyway | Scripts em SQL puro; simples; muito usado com Spring | Rollback automático só na versão paga |
| B) Liquibase | Changelogs em XML/YAML/SQL, rollback incluso | Mais verboso e mais conceitos para aprender |

- **Escolha do Gustavo:** A, Flyway, com dois conjuntos de scripts: `db/migration/autenticador` e `db/migration/tenant`.
- Sem ADR: é a escolha comum, sem surpresa.

### D8: Quando e como migrar os bancos das **Empresas**?
| Opção | Prós | Contras |
|---|---|---|
| A) Na inicialização da API, em todas as **Empresas** ativas; a falha em uma não impede as outras | Todos os bancos sempre atualizados | A inicialização fica mais lenta conforme o número de **Empresas** cresce |
| B) No primeiro acesso de cada **Empresa** | A inicialização fica rápida | A primeira requisição pode demorar ou falhar no meio do uso |
| C) Um comando, job ou endpoint separado | O padrão em empresas grandes | Mais uma peça para operar |

- **Escolha do Gustavo:** A, na inicialização, com a falha isolada por **Empresa**. A opção C (um endpoint de migrations) fica registrada como evolução futura.
- Sem ADR: é fácil de reverter.
- **Revisto na T3.2 (2026-12-09):** o Gustavo trocou para **A**, sem cache: "não faz sentido agora". A consulta é uma só, pelo índice único do slug, buscando só id, slug e status; a suspensão vale na hora em todas as instâncias. Se a medição um dia mostrar gargalo no autenticador, o cache entra no `TenantRegistry`, sem mudar quem o usa.

### D9: Como guardar as credenciais e com quais usuários acessar os bancos?
- **Escolha do Gustavo:** usuário por **Empresa** com a senha criptografada (AES-GCM); provisionador dedicado sem superusuário; `REVOKE CONNECT FROM PUBLIC`; `parking_auth_app` no autenticador.
- **ADR:** [0004](../decisoes/0004-menor-privilegio-nos-bancos.md).

### D10: Como verificar a cada requisição se a **Empresa** existe e está ativa?
| Opção | Prós | Contras |
|---|---|---|
| A) Consulta ao autenticador em toda requisição | A suspensão vale na hora | Uma consulta extra por requisição; o autenticador vira gargalo |
| B) Cache em memória com expiração curta (ex.: 1 minuto), invalidado na suspensão | Rápido; quase imediato | Com várias instâncias da API, a suspensão pode levar até 1 minuto para valer nas outras |

- **Escolha do Gustavo:** B, com Caffeine: expiração de 1 minuto, tamanho máximo, sem guardar slugs inexistentes e limpo na hora da suspensão.
- Sem ADR: é fácil de reverter.
- **Revisto na T3.2 (2026-12-09):** o Gustavo trocou para **A**, sem cache: "não faz sentido agora". A consulta é uma só, pelo índice único do slug, buscando só id, slug e status; a suspensão vale na hora em todas as instâncias. Se a medição um dia mostrar gargalo no autenticador, o cache entra no `TenantRegistry`, sem mudar quem o usa.

### D11: Que resposta dar quando a **Empresa** não pode ser atendida?
- **Escolha do Gustavo:** `ProblemDetail` em toda a API, com `400 TENANT_REQUIRED`, `403` genérico para **Empresa** inexistente, `403 TENANT_SUSPENDED`, `503 TENANT_UNAVAILABLE` e `409` para conflitos de status. "Indisponível" é um estado só em memória.
- **ADR:** [0005](../decisoes/0005-respostas-de-erro-de-empresa.md).

### D12: Como proteger os endpoints da plataforma antes da autenticação existir?
| Opção | Prós | Contras |
|---|---|---|
| A) Chave de API provisória no header (`X-Platform-Key`), lida de variável de ambiente | Simples; nada fica aberto | É temporária e será descartada |
| B) Endpoints da plataforma ativos só no perfil `dev` | Zero código de segurança | Nenhuma proteção se o perfil vazar |
| C) Adiantar o login do **Admin da plataforma** | Já no formato definitivo | Puxa o ciclo de autenticação para dentro deste |

- **Escolha do Gustavo:** A, chave de API provisória.
- Sem ADR: é temporária.

### D13: O provisionamento é síncrono ou assíncrono?
| Opção | Prós | Contras |
|---|---|---|
| A) Síncrono: a requisição espera o banco ser criado e migrado (segundos) | Simples; a resposta já diz se deu certo | A requisição demora; se cair no meio, é preciso retomar |
| B) Assíncrono: responde `202 Accepted` e processa em segundo plano | Escala melhor | Exige fila, consulta de status e propagação de contexto entre threads |

- **Escolha do Gustavo:** A, síncrono, com status e reprocessamento idempotente.
- Sem ADR: é fácil de evoluir para assíncrono.

### D14: Como ficam os logs?
| Opção | Prós | Contras |
|---|---|---|
| A) MDC com `tenant` e `requestId`, em texto legível no `dev` e JSON estruturado fora dele (suporte nativo do Spring Boot) | Legível localmente; pronto para ferramentas de log em produção | Duas configurações |
| B) MDC, sempre em texto | Simples | Difícil de pesquisar em ferramentas de log |
| C) MDC, sempre em JSON | Um único formato | Ruim de ler no terminal |

- **Escolha do Gustavo:** A. O `requestId` vem do header `X-Request-ID` quando ele é recebido.
- Sem ADR: é fácil de reverter.
- **Revisto na T3.2 (2026-12-09):** o Gustavo trocou para **A**, sem cache: "não faz sentido agora". A consulta é uma só, pelo índice único do slug, buscando só id, slug e status; a suspensão vale na hora em todas as instâncias. Se a medição um dia mostrar gargalo no autenticador, o cache entra no `TenantRegistry`, sem mudar quem o usa.

### D15: Como provar o isolamento (objetivo de aprendizado 5)?
| Opção | Prós | Contras |
|---|---|---|
| A) Um teste de integração automatizado com Testcontainers (PostgreSQL real em container) | A prova se repete a cada build; ótimo para demonstrar no PDI | É preciso aprender Testcontainers (testes não estão entre os objetivos) |
| B) Um roteiro manual com `curl` documentado | Nada novo para aprender | Não se repete sozinho e se quebra sem ninguém perceber |

- **Escolha do Gustavo:** A, um teste de isolamento com Testcontainers, que provisiona as **Empresas** pelo mesmo serviço de provisionamento.
- Sem ADR.

### D16: Qual é o ciclo de vida da **Empresa**?
- **Escolha do Gustavo:** `PROVISIONING → ACTIVE ↔ SUSPENDED`, com `FAILED` (reprocessável ou suspensível), travamento otimista e histórico de status com motivo obrigatório na suspensão.
- **ADR:** [0006](../decisoes/0006-ciclo-de-vida-da-empresa.md), que também registra a discussão sobre suspender durante o provisionamento.

### D17: Em que ordem construir?
- **Escolha do Gustavo:** padronizar primeiro a criação das **Empresas**. O provisionamento vem logo depois da infraestrutura base, e as **Empresas** de demonstração são criadas pelo mesmo fluxo, por um inicializador do perfil `dev`. Isso substitui a ideia inicial do provisionamento como última fase.
- Sem ADR: é uma decisão de processo, não de arquitetura.

## 8. Riscos

| Risco | Impacto | Mitigação |
|---|---|---|
| A **Empresa** "vaza" para a próxima requisição na mesma thread | Crítico: uma **Empresa** vê os dados de outra | Limpar o contexto num `finally`, no filtro; teste de isolamento (D15) |
| O roteamento cai no banco padrão quando não há **Empresa** | Crítico | Sem `defaultTargetDataSource`; erro explícito ([0002](../decisoes/0002-roteamento-sem-fallback.md)) |
| O usuário de uma **Empresa** se conecta ao banco de outra (`CONNECT` padrão de `PUBLIC`) | Crítico | `REVOKE CONNECT ... FROM PUBLIC` no provisionamento ([0004](../decisoes/0004-menor-privilegio-nos-bancos.md)) |
| SQL injection no `CREATE DATABASE` e no `CREATE ROLE`, que não aceitam parâmetros | Crítico | O nome vem do slug, validado por expressão regular antes da execução ([0003](../decisoes/0003-identificacao-da-empresa-e-nome-do-banco.md)) |
| A credencial do provisionador vaza | Alto: dá poder sobre os usuários de todas as **Empresas** | Sem `SUPERUSER`; usada só no provisionamento; evolução: serviço separado ([0004](../decisoes/0004-menor-privilegio-nos-bancos.md)) |
| A transação abre a conexão antes de a **Empresa** ser definida (ex.: `open-in-view`) | Alto | Desligar `spring.jpa.open-in-view`; o filtro da **Empresa** roda antes de tudo |
| O número total de conexões estoura o `max_connections` do servidor | Alto: novas **Empresas** não conectam | Pools pequenos, conexões ociosas fechadas, criação sob demanda (D6) |
| O banco de uma **Empresa** cai e o load balancer tira a instância inteira do ar | Alto: todas as **Empresas** afetadas | A readiness depende só do autenticador ([0002](../decisoes/0002-roteamento-sem-fallback.md)) |
| Credenciais das **Empresas** vazam | Alto | Usuário por **Empresa** e senha criptografada ([0004](../decisoes/0004-menor-privilegio-nos-bancos.md)) |
| Endpoints da plataforma ficam abertos antes da autenticação | Alto | Chave provisória (D12) |
| O cache de **Empresas** é inundado com slugs aleatórios (DoS) | Médio | Cache limitado, sem guardar slugs inexistentes (D10) |
| O provisionamento falha no meio e o reprocessamento duplica ou trava | Médio | Cada passo consulta o catálogo antes de agir; a senha é redefinida se não foi salva (D13) |
| A migration falha em uma **Empresa** | Médio | Falha isolada; **Empresa** indisponível só em memória e registrada em log (D8) |
| Duas mudanças de status simultâneas na mesma **Empresa** | Médio: uma sobrescreve a outra em silêncio | Travamento otimista e `409` ([0006](../decisoes/0006-ciclo-de-vida-da-empresa.md)) |
| Código em outra thread (`@Async`) perde a **Empresa** | Médio | Evitar neste ciclo; documentar que o contexto precisa ser propagado manualmente |
| Incompatibilidades do Flyway com o Spring Boot 4 | Médio | Verificar as versões no primeiro passo do plano (há relatos de problema) |

## 9. Perguntas em aberto

- Nenhuma decisão em aberto para este ciclo.
- Para o ciclo de check-in: o **Cliente** é sempre quem estaciona? Uma empresa pode pagar o estacionamento de funcionários de terceiros (mensalista empresarial)?

## 10. Referências

- [Spring: Dynamic DataSource Routing (blog oficial)](https://spring.io/blog/2007/01/23/dynamic-datasource-routing/)
- [Baeldung: A Guide to Spring AbstractRoutingDataSource](https://www.baeldung.com/spring-abstract-routing-data-source)
- [Spring: Integrar o multi-tenant do Hibernate com Spring Data JPA](https://spring.io/blog/2022/07/31/how-to-integrate-hibernates-multitenant-feature-with-spring-data-jpa-in-a-spring-boot-application)
- [Hibernate 7: MultiTenancySettings (Javadoc)](https://docs.hibernate.org/orm/7.2/javadocs/org/hibernate/cfg/MultiTenancySettings.html)
- [Hibernate 7: Optimistic and pessimistic locking](https://docs.hibernate.org/orm/7.0/introduction/html_single/Hibernate_Introduction.html#optimistic-and-pessimistic-locking)
- [Reflectoring: Flyway com multi-tenancy no Spring Boot](https://reflectoring.io/flyway-spring-boot-multitenancy)
- [Baeldung: Flyway com múltiplos bancos no Spring Boot](https://www.baeldung.com/spring-boot-flyway-multiple-databases)
- [Spring Boot 4: Inicialização de banco (Flyway)](https://docs.spring.io/spring-boot/4.0/how-to/data-initialization.html)
- [Flyway: issue "Can't integrate with SpringBoot 4"](https://github.com/flyway/flyway/issues/4165)
- [HikariCP: About Pool Sizing](https://github.com/brettwooldridge/HikariCP/wiki/About-Pool-Sizing)
- [PostgreSQL 17: Role attributes (CREATEDB, CREATEROLE)](https://www.postgresql.org/docs/17/role-attributes.html)
- [PostgreSQL 17: Privileges (padrões de PUBLIC)](https://www.postgresql.org/docs/17/ddl-priv.html)
- [RFC 9457: Problem Details for HTTP APIs](https://www.rfc-editor.org/rfc/rfc9457)
- [Spring Framework: Error Responses](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-ann-rest-exceptions.html)
- [OWASP Cloud Tenant Isolation](https://owasp.org/projects/cloud-tenant-isolation)
- [AWS: Práticas de segurança em SaaS multi-tenant](https://aws.amazon.com/blogs/security/security-practices-in-aws-multi-tenant-saas-environments)
- [AWS Well-Architected SaaS Lens: SEC 2, acesso entre tenants](https://wa.aws.amazon.com/saas.question.SEC_2.en.html)

## 11. Revisão

**Data:** 2026-12-03

**Checklist:**
| Item | Resultado |
|---|---|
| Objetivo e escopo | Atenção, resolvido: escopo mantido num ciclo, com ordem de construção definida (D17) |
| Regras de negócio | Atenção, resolvido: slug imutável (RN-12) e motivo obrigatório na suspensão (RN-13) |
| Isolamento entre Empresas | Problema, resolvido: `REVOKE CONNECT FROM PUBLIC` ([0004](../decisoes/0004-menor-privilegio-nos-bancos.md)) |
| Segurança | Problema, resolvido: provisionador sem superusuário e API sem superusuário ([0004](../decisoes/0004-menor-privilegio-nos-bancos.md)); cache limitado contra DoS |
| Logs e observabilidade | Atenção, resolvido: `X-Request-ID` e histórico e auditoria de status |
| Decisões | Atenção, resolvido: a escolha do servidor foi mantida fora do escopo, mas com host, porta e banco por **Empresa** no cadastro |
| Consistência | Problema, resolvido: as **Empresas** de demonstração passam a ser criadas pelo provisionamento (D17) |
| Aprendizado | Atenção, resolvido: conceitos adicionados (atributos e privilégios do PostgreSQL, AES-GCM, `ProblemDetail`, correlation id, Caffeine, advisory lock, expand and contract, Testcontainers) |

**Principais mudanças:**
1. O Gustavo achou que o provisionamento exigiria um superusuário. A revisão mostrou que `CREATEDB` + `CREATEROLE` bastam no PostgreSQL 16 ou superior, e que o `CONNECT` padrão de `PUBLIC` anulava o isolamento por usuário.
2. A ordem de construção foi invertida por decisão do Gustavo: padronizar primeiro a criação das **Empresas**.
3. Novas regras: slug imutável, motivo obrigatório na suspensão e histórico de status.
4. Ideias do Gustavo registradas como evolução futura: endpoint de migrations sob demanda.

**ADRs criados:** 0001 a 0006. As decisões D1, D2, D5 a D8, D10, D12 a D15 e D17 não atendem aos critérios de ADR e ficam registradas só nesta análise.
