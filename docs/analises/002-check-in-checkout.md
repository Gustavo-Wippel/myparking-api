# Análise 002: Check-in, checkout e preços

- **Status:** aprovada
- **Data:** 2026-12-10 (revisada em 2026-12-10)
- **ADRs relacionados:** [0008](../decisoes/0008-tabela-de-precos-versionada.md), [0009](../decisoes/0009-dinheiro-com-duas-casas-sem-arredondamento.md), [0010](../decisoes/0010-concorrencia-no-check-in-e-no-checkout.md)
- **Glossário:** [GLOSSARY.md](../../GLOSSARY.md), seção "Estacionamento"

## 1. Objetivo

O MyParking já sabe isolar as **Empresas**, mas ainda não faz o que um estacionamento faz: registrar a entrada de um veículo, saber quem está lá dentro e cobrar na saída.
Este ciclo entrega esse fluxo ponta a ponta para o **Avulso**: **Check-in** numa **Unidade**, a lista das **Estadias** em aberto, **Checkout** com o valor calculado pela **Tabela de preços** da **Unidade**. É também o que a tela da apresentação do PDI vai mostrar.

## 2. O que o Gustavo quer aprender

Ao final do ciclo, o Gustavo deve saber explicar e demonstrar:

1. **Dinheiro:** por que `BigDecimal` e nunca `double`, e onde o arredondamento apareceria.
2. **Tempo:** `Instant`, UTC, `timestamptz` e um relógio injetável (`Clock`) para testar "agora".
3. **Concorrência:** a corrida "consulta, depois grava" no **Check-in** (demonstrada com dois `curl` simultâneos antes do índice único parcial e fechada por ele) e a trava pessimista no **Checkout**.
4. **Modelo de domínio rico:** o cálculo do valor como uma regra pura, testável sem banco nem Spring, com os limites (**Tolerância**, primeira hora, **Fração**, **Teto diário**) cobertos por testes.

## 3. Estado atual

**Já existe (plano 001):**
- Banco por **Empresa**, com o roteamento pelo header `X-Tenant-ID` (perfis `dev` e `test`) e o `ProblemDetail` em toda a API.
- Migrations das **Empresas** em `db/migration/tenant`, aplicadas no provisionamento e na inicialização em todas as **Empresas** ativas. Uma tabela nova entra como `V2__...` e chega a todas sozinha.
- A unidade de persistência `tenant` (pacote `com.myparking.api.tenant`), com `@Version` e `TransactionTemplate` já usados no ciclo de vida da **Empresa**.
- O teste de isolamento com Testcontainers (`TenantIsolationIT`).

**Esboços que este ciclo substitui:**
- `Brand`, `Vehicle` e `ParkingSession`: classes vazias, sem JPA.
- `ParkingController` com `POST /parking/checkin`, que valida o corpo e responde `501`.
- `cars.json` com 2 carros, sem tipo (carro ou moto) e sem modelos genéricos.

**Falta:** **Unidade**, **Tabela de preços**, **Estadia**, o cálculo do valor, o **Catálogo de veículos** completo e as tabelas no banco das **Empresas**.

## 4. Escopo

- **Dentro:**
  - **Unidade:** criar, listar e editar nome e endereço.
  - **Tabela de preços** da **Unidade**, versionada: definir uma nova versão e consultar a vigente.
  - **Check-in** do **Avulso** numa **Unidade** (placa, marca e modelo).
  - **Checkout** com o valor calculado e gravado.
  - Consultas: **Estadias** em aberto de uma **Unidade** e uma **Estadia** pelo id.
  - **Catálogo de veículos** em `vehicle-catalog.json` (era `cars.json`, renomeado na T1.2), com carros, motos e modelos genéricos.
- **Fora (fica para depois):**
  - **Mensalista** e cadastro de **Cliente** (responde à pergunta aberta da análise 001: fica para um ciclo próprio).
  - Forma de pagamento (dinheiro, Pix, cartão), comprovante e cancelamento de **Check-in**.
  - Histórico de **Estadias** encerradas com filtros e relatórios de faturamento.
  - Consulta prévia do valor antes do **Checkout** (o Gustavo não vê uso: o valor vem na resposta do **Checkout**).
  - Quem fez cada **Check-in** e **Checkout** e as restrições por **Perfil** (ex.: só o **Gestor** muda preço): ciclo de autenticação.
  - Excluir ou desativar **Unidade**, editar o catálogo, placa estrangeira.
- **Evoluções futuras registradas:**
  - **Regras dinâmicas de cobrança**, diferentes por região e por temporada do ano (ideia do Gustavo). As versões da **Tabela de preços** (D8) e o cálculo isolado (D9) são a base: uma temporada vira uma versão com período de vigência, e uma segunda regra vira uma *Strategy*.
  - **Simulador de cobrança no front:** o **Gestor** informa os valores da tabela e vê quanto custaria, por exemplo, uma **Estadia** de 1h15 (ideia do Gustavo). Usaria o mesmo cálculo do backend.
  - Chave de idempotência (`Idempotency-Key`) para o duplo clique do front (D24).

## 5. Requisitos

### Funcionais
- RF-01: Criar uma **Unidade** com nome e endereço.
- RF-02: Listar as **Unidades** da **Empresa**.
- RF-03: Editar o nome e o endereço de uma **Unidade**.
- RF-04: Definir a **Tabela de preços** de uma **Unidade**, o que cria uma nova versão, vigente a partir do momento da gravação.
- RF-05: Consultar a **Tabela de preços** vigente de uma **Unidade**.
- RF-06: Fazer o **Check-in** de um veículo numa **Unidade**, informando placa, marca e modelo; abre uma **Estadia**.
- RF-07: Fazer o **Checkout** de uma **Estadia** em aberto; fecha a **Estadia** com o horário de saída e o valor cobrado.
- RF-08: Listar as **Estadias** em aberto de uma **Unidade**.
- RF-09: Consultar uma **Estadia** pelo id (com o valor, depois do **Checkout**).
- RF-10: Consultar o **Catálogo de veículos**: marcas e modelos, com o tipo de cada modelo.

### Regras de negócio
- **RN-01:** Toda **Estadia** pertence a uma **Unidade**.
- **RN-02:** O **Check-in** só é aceito numa **Unidade** que já tenha **Tabela de preços**; senão, `409` ("a **Unidade** ainda não tem **Tabela de preços**").
- **RN-03:** A placa aceita os formatos brasileiros antigo (`ABC1234`) e Mercosul (`ABC1D23`), com ou sem hífen e em qualquer caixa. É gravada em maiúsculas e sem hífen. Outro formato: `400`.
- **RN-04:** Marca e modelo são obrigatórios e precisam existir no **Catálogo de veículos**; senão, `400`. Cada marca tem um modelo genérico ("Outro (carro)", "Outro (moto)") para cada tipo de veículo que fabrica, e a marca "Outra" tem os dois, para que nenhum veículo fique sem **Check-in** (refinado na T1.2: a Fiat não tem "Outro (moto)").
- **RN-05:** O tipo do veículo (carro ou moto) vem do modelo escolhido no **Catálogo de veículos**; o **Check-in** não o pede. Os genéricos são "Outro (carro)" e "Outro (moto)".
- **RN-06:** A **Estadia** guarda uma cópia do nome da marca e do modelo: mudar o catálogo não muda o histórico.
- **RN-07:** Uma placa só pode ter uma **Estadia** em aberto por **Unidade**; um segundo **Check-in** responde `409`. Duas camadas, como no slug da **Empresa**: o service consulta antes (o caso comum, com mensagem clara) e um índice único parcial barra a corrida, que o service traduz para o mesmo `409` (D13).
- **RN-08:** O horário do **Check-in** e o do **Checkout** são os do servidor, em UTC. Ninguém informa o horário, e não há **Check-in** retroativo.
- **RN-09:** A **Estadia** é cobrada pela versão da **Tabela de preços** vigente no **Check-in**, mesmo que o preço mude antes do **Checkout**.
- **RN-10:** Mudar a **Tabela de preços** cria uma versão nova; as versões anteriores nunca são alteradas.
- **RN-11:** A **Tabela de preços** tem, para carro e para moto: **Tolerância** (minutos), valor da primeira hora, duração da **Fração** (minutos), valor da **Fração** e **Teto diário**. A primeira hora tem sempre 60 minutos. Valores de R$ 0,00 a R$ 9.999,99; minutos de 0 a 1.440 (24h); duração da **Fração** > 0; **Teto diário** ≥ valor da primeira hora. Fora disso, `400` (D32).
- **RN-12:** Cálculo do valor de uma **Estadia** com duração `d`:
  1. Se `d` ≤ **Tolerância**, o valor é zero.
  2. Senão, cada período completo de 24 horas, contado a partir do **Check-in**, custa o **Teto diário**.
  3. O que sobra depois dos períodos completos, se houver, custa a primeira hora mais uma **Fração** por intervalo começado além da primeira hora, limitado ao **Teto diário**.
  4. A **Tolerância** vale só para a **Estadia** inteira, nunca para os períodos seguintes.

  Com a tabela de exemplo (**Tolerância** de 15 min, primeira hora a R$ 10,00, **Fração** de 15 min a R$ 3,00, **Teto diário** de R$ 50,00):

  | Duração | Valor | Por quê |
  |---|---|---|
  | 10 min | R$ 0,00 | dentro da **Tolerância** |
  | 15min00s | R$ 0,00 | a **Tolerância** inclui o limite |
  | 15min01s | R$ 10,00 | passou da **Tolerância**: primeira hora inteira, sem descontar os 15 min |
  | 1h00min | R$ 10,00 | só a primeira hora |
  | 1h00min01s | R$ 13,00 | uma **Fração** começada é cobrada inteira |
  | 2h20min | R$ 28,00 | 10 + 6 **Frações** × 3 |
  | 9h | R$ 50,00 | 10 + 32 × 3 = 106, limitado ao **Teto diário** |
  | 24h | R$ 50,00 | um período completo |
  | 24h10min | R$ 60,00 | 50 + primeira hora, sem nova **Tolerância** |
  | 26h | R$ 72,00 | 50 + (10 + 4 × 3) |
- **RN-13:** Valores em reais com duas casas decimais, sem arredondamento: o valor de uma **Estadia** é sempre uma soma de valores da tabela. O valor cobrado comporta até R$ 9.999.999.999,99, com folga para **Estadias** longas (D32).
- **RN-14:** Só se faz **Checkout** de uma **Estadia** em aberto; senão, `409` ("**Estadia** já encerrada"). Dois **Checkouts** simultâneos da mesma **Estadia** entram em fila: o segundo vê a **Estadia** encerrada e recebe esse `409` (D24). A espera na fila é de no máximo 3 segundos; passado isso, `409` ("**Estadia** em processamento, tente novamente") (D30).
- **RN-15:** Uma **Unidade** não é excluída neste ciclo: ela tem **Estadias** no histórico.
- **RN-16:** Duas **Unidades** da mesma **Empresa** não podem ter o mesmo nome. A comparação ignora maiúsculas e minúsculas ("Centro" e "centro" são o mesmo nome); o nome é gravado como foi digitado. Duplicado: `409`, com as mesmas duas camadas da RN-07 (D31).
- **RN-17:** O endereço da **Unidade** tem cidade e UF em campos próprios (UF entre as 27 siglas) e o resto (logradouro, número, complemento) em texto livre (D31).
- **RN-18:** Se o horário do **Checkout** vier antes do horário do **Check-in** (relógios de servidores diferentes), a saída é gravada igual à entrada (duração zero) e o caso é registrado em log como `WARN` (D33).

### Não funcionais
- **Isolamento entre tenants:** **Unidades**, **Tabelas de preços** e **Estadias** ficam no banco de cada **Empresa**, pelo roteamento do plano 001. Os ids são sequenciais por banco (D29): a "**Unidade** 1" da **Empresa** A e a da B são registros diferentes, cada um no próprio banco, e uma requisição só enxerga o banco da própria **Empresa**. O **Catálogo de veículos** é o único dado comum, e é só leitura, sem nada de nenhuma **Empresa**. O `TenantIsolationIT` ganha a prova de que uma **Estadia** de uma **Empresa** não aparece na outra.
- **Segurança:** neste ciclo quem chama é anônimo dentro da **Empresa** (header `X-Tenant-ID`, só em `dev` e `test`; fora deles, nenhum endpoint de **Empresa** é atendido). Toda entrada é validada (placa, catálogo, valores da tabela). A placa pode ser dado pessoal pela LGPD quando ligada a alguém: não é exposta a quem não é da **Empresa**.
- **Logs e observabilidade:** **Check-in**, **Checkout** e mudança de **Tabela de preços** são registrados em log com `tenant`, `requestId`, **Unidade** e **Estadia**, sem a placa (D27). Um `409` de corrida no **Checkout** e o `409` de placa duplicada são registrados como `WARN`.
- **Desempenho:** o índice único parcial das **Estadias** em aberto (RN-07) também atende a lista de RF-08. O cálculo é feito em memória, sem consultas extras. O volume é de dezenas a centenas de **Estadias** por dia por **Unidade**: nada de paginação neste ciclo na lista das abertas.

## 6. Conceitos

**`BigDecimal` versus `double`.** O `double` guarda números em binário, e muitos decimais não têm representação exata: `0.1 + 0.2` dá `0.30000000000000004`. Para dinheiro, isso vira centavos sumindo ou aparecendo. O `BigDecimal` guarda o número em decimal, exato. Cuidados: criar com texto (`new BigDecimal("10.00")`, nunca `new BigDecimal(10.0)`), comparar com `compareTo` (no `equals`, `10.0` e `10.00` são diferentes, porque a escala conta) e, quando houver divisão, informar a escala e o modo de arredondamento (`RoundingMode`). Neste ciclo só há soma e multiplicação por inteiro, por isso não há arredondamento (RN-13). Com desconto percentual, imposto ou rateio, haveria: `HALF_UP` (o comercial: 0,005 sobe) ou `HALF_EVEN` (o bancário: o 5 vai para o par, sem viés em somas grandes).

**`numeric(10,2)` no Postgres.** O tipo decimal exato do banco: até 10 dígitos, 2 depois da vírgula (até 99.999.999,99). É o par natural do `BigDecimal`. `real` e `double precision` têm o mesmo problema do `double`. O tipo `money` do Postgres depende da configuração de localidade do servidor e é desaconselhado.

**`Instant`, UTC e `timestamptz`.** Um `Instant` é um ponto absoluto na linha do tempo, sem fuso: "agora" é o mesmo `Instant` em São Paulo e em Lisboa. No Postgres, `timestamptz` guarda esse ponto (internamente em UTC) e só converte para um fuso ao exibir. O `timestamp` sem fuso guarda um "horário de parede" e é a fonte clássica de bugs: o mesmo valor quer dizer momentos diferentes conforme o fuso de quem gravou. Regra deste ciclo: tudo em UTC no servidor (JVM, Hibernate e banco). O fuso da **Unidade** só serviria para exibir, e o cálculo (RN-12) não depende dele, porque conta períodos de 24h, não dias do calendário. Também não depende de horário de verão.

**Relógios pouco confiáveis (*clock skew*).** Cada servidor tem o próprio relógio, e eles nunca batem exatamente; o NTP aproxima, mas pode até fazer o relógio voltar no tempo ao corrigi-lo. Comparar horários de máquinas diferentes, como a entrada gravada pela instância A e a saída pela B, pode dar resultados impossíveis (saída antes da entrada). A defesa é dupla: NTP na infraestrutura e uma regra explícita no código (RN-18). É o assunto do capítulo 8 do livro *Designing Data-Intensive Applications*.

**`Clock` injetável.** Código que chama `Instant.now()` direto não dá para testar nos limites: como provar o caso de "15min01s"? O `java.time.Clock` é o relógio como dependência: em produção, `Clock.systemUTC()`; nos testes, `Clock.fixed(...)` ou um relógio que se avança à mão. É a mesma ideia de injetar qualquer outra dependência.

**Corrida "consulta, depois grava" (*check-then-act*, ou TOCTOU, *time of check to time of use*).** Duas requisições consultam "a placa está aberta?" ao mesmo tempo, as duas veem "não" e as duas gravam. Pelo MVCC, quem lê não espera quem escreve, então a consulta não enxerga o que a outra transação ainda não confirmou. É o bug de concorrência mais comum em entrevistas e em produção. As defesas são uma restrição no banco (índice único), uma trava ou aceitar o risco (D13).

**Índice único parcial.** Um índice `UNIQUE` que vale só para as linhas de uma condição: `CREATE UNIQUE INDEX ... ON estadia (unidade_id, placa) WHERE saida IS NULL` impede duas **Estadias** abertas da mesma placa na **Unidade**, mas permite qualquer número de encerradas. É a segunda camada da D13. Quando ele barra um `INSERT`, o Postgres devolve o erro `23505` (*unique_violation*) com o nome do índice, o Spring o transforma em `DataIntegrityViolationException`, e o service o traduz para `409`, como já acontece com o slug da **Empresa**. O mesmo vale para o nome da **Unidade**, com um índice único sobre `lower(nome)` (um índice de expressão).

**Tempo máximo de espera pela trava (`lock_timeout`).** Sem um limite, uma transação esperando uma trava espera para sempre, e segura uma thread e uma conexão do pool. Com o limite, o Postgres desiste e devolve um erro, que vira uma resposta controlada. No JPA, é a dica `jakarta.persistence.lock.timeout`.

**Trava pessimista (`SELECT ... FOR UPDATE`).** Ao ler a linha, a transação a trava; outra transação que queira travá-la espera até a primeira terminar e então lê o valor novo. No JPA é `@Lock(LockModeType.PESSIMISTIC_WRITE)` no método do repository. Bom quando refazer custa caro ou quando se quer a regra decidida com o dado atual; o cuidado é manter a transação curta, para a espera ser curta. É a escolha do **Checkout** (D24).

**Trava otimista (`@Version`).** Ninguém trava nada: cada linha tem uma versão, e o `UPDATE` só acontece se a versão ainda for a lida (`WHERE version = ?`). Quem chegar depois atualiza zero linhas e recebe um erro. É o padrão quando a disputa é rara, e foi usado no ciclo de vida da **Empresa** (T4.1). Comparada com a pessimista: detecta o conflito depois do trabalho feito, em vez de evitá-lo.

**Idempotência.** Uma operação é idempotente quando repeti-la dá o mesmo resultado que fazê-la uma vez. `POST` não é idempotente: dois cliques podem criar duas coisas. A chave de idempotência (`Idempotency-Key`, um rascunho da IETF) faz o servidor reconhecer a repetição e devolver a mesma resposta. Fica como evolução (D24).

**Versionamento de dados (só acrescentar, nunca alterar).** Em vez de sobrescrever a **Tabela de preços**, cada mudança cria uma linha nova com o instante em que passou a valer. A **Estadia** aponta para a versão usada. É o mesmo princípio de um extrato bancário: o passado não muda. Também é a base para vigências futuras, como as temporadas.

**Cópia de dados no momento do fato (*snapshot*).** A **Estadia** guarda o nome da marca e do modelo, e não só uma referência ao catálogo. Se o catálogo mudar, o histórico continua dizendo o que foi registrado. Pedidos de e-commerce fazem o mesmo com o preço e a descrição do produto.

**Modelo de domínio rico e função pura.** O cálculo (RN-12) recebe a tabela, a entrada e a saída e devolve o valor, sem banco, sem Spring e sem relógio. Isso o torna testável em milissegundos, com uma tabela de casos (os limites da RN-12 viram testes parametrizados), e é o ponto de extensão para regras futuras.

***Strategy* e YAGNI.** *Strategy* é o padrão que troca um algoritmo por outro por trás de uma interface (ex.: uma `PricingPolicy` por temporada). YAGNI (*You Aren't Gonna Need It*) é o princípio de não construir a abstração antes da segunda necessidade real. Este ciclo segue o YAGNI: uma regra só, isolada (D9).

## 7. Decisões

As decisões de escopo, já fechadas e simples de reverter:

| | Decisão | Escolha do Gustavo |
|---|---|---|
| D1 | O que o ciclo entrega | **Check-in**, **Checkout**, **Estadias** em aberto e **Tabela de preços**. Pagamento só como valor cobrado, sem forma de pagamento |
| D3 | **Avulso** e **Mensalista** | Só **Avulso**; **Mensalista** e **Cliente** num ciclo próprio |
| D5 | Preço por tipo de veículo | Carro e moto |
| D6 | **Usuário** neste ciclo | Anônimo dentro da **Empresa**; "quem fez" vai para o ciclo de autenticação |
| D12 | Formato da placa | Antigo e Mercosul, normalizada (RN-03) |
| D16 | Modelo fora do catálogo | Genéricos "Outro" por marca, só dos tipos que a marca fabrica (refinado na T1.2), e a marca "Outra" com os dois (RN-04) |
| D17 | Carro ou moto | Derivado do modelo no catálogo (RN-05) |
| D18 | **Unidade** sem **Tabela de preços** | Bloqueia o **Check-in** com `409` (RN-02) |
| D19 | Consulta prévia do valor | Fora do ciclo |
| D20 | O que se faz com a **Unidade** | Criar, listar e editar; sem excluir (RN-15) |
| D21 | Limites do cálculo | Os da RN-12 |
| D22 | O que a tabela configura | Os campos e validações da RN-11 |
| D25 | Consultas | **Estadias** em aberto da **Unidade** e **Estadia** pelo id; histórico fica para relatórios |
| D26 | Catálogo para o front | Um `GET` com marcas e modelos (e o tipo de cada modelo), para o front não duplicar o `cars.json` (RF-10) |
| D27 | Placa nos logs | Não: os logs levam os ids da **Unidade** e da **Estadia** (minimização de dados, LGPD) |
| D28 | Precisão do horário | Segundos: o `Clock` é truncado a segundos, a menor unidade das regras, e o Java e o Postgres guardam o mesmo valor |
| D29 | Tipo do id de **Unidade**, **Tabela de preços** e **Estadia** | `bigint` sequencial (recomendação era UUID v7, como na **Empresa**). Para o Gustavo, o UUID é grande demais, e cada banco já é de uma **Empresa** só. Consequências aceitas: o mesmo id existe em **Empresas** diferentes (os logs se distinguem pelo `tenant` no MDC) e o id revela o volume de movimento a quem é da própria **Empresa** |
| D30 | Espera máxima pela trava do **Checkout** | 3 segundos (`lock_timeout`); estourou, `409` "**Estadia** em processamento, tente novamente" e `WARN` (RN-14) |
| D31 | Nome e endereço da **Unidade** | Nome único na **Empresa**, comparado em minúsculas (RN-16); cidade e UF em campos próprios, pensando em relatórios de cobrança por estado e nas regras por região (RN-17) |
| D32 | Limites dos valores | Tabela: até R$ 9.999,99 e 1.440 minutos (RN-11); valor cobrado em `numeric(12,2)` (RN-13). Sem isso, um valor gigante estouraria a coluna e viraria `500` em vez de `400` |
| D33 | Saída antes da entrada (relógios de servidores diferentes) | Corrigir para duração zero e registrar `WARN` (RN-18), como o OpenTelemetry faz com durações de spans. Recusadas: gravar como veio (dado incoerente nos relatórios), recusar o **Checkout** (o **Operador** preso por falha de infra) e usar o relógio do Postgres (os testes de limite com `Clock` ficariam difíceis). O NTP sincronizado nos servidores é pré-requisito de infraestrutura |
| D34 | Duas edições simultâneas da mesma **Unidade** (decidida na T2.2) | A última gravação vence. Recusadas: trava otimista com a versão indo e voltando entre o `GET` e o `PUT` (o par `ETag` / `If-Match` do HTTP), que acrescenta contrato para um risco quase inexistente; e trava pessimista, que não serve, porque não há transação aberta entre o `GET` e o `PUT`. Editar **Unidade** é raro e só o **Gestor** o faz |

### D2: A **Unidade** entra neste ciclo?
| Opção | Prós | Contras |
|---|---|---|
| A) Sim, com cadastro mínimo; toda **Estadia** aponta para uma **Unidade** | **Estadias** em aberto e preço são naturalmente por **Unidade**; o ciclo de autenticação só restringe o **Operador** às **Unidades** dele | Um cadastro a mais neste ciclo |
| B) Não; a **Estadia** pertence à **Empresa** | Ciclo menor | Acrescentar a **Unidade** depois exige migrar as **Estadias** já gravadas |

- **Escolha do Gustavo:** A.

### D4: Qual modelo de cobrança?
| Opção | 2h20 | Prós | Contras |
|---|---|---|---|
| A) Hora cheia (R$ 10 por hora começada) | R$ 30 | Simples | Injusto com quem passa poucos minutos da hora |
| B) Primeira hora + **Frações** | R$ 28 | Mais justo | Sem teto, 9h custam R$ 106 |
| C) B com **Tolerância** e **Teto diário** | R$ 28 | O que a maioria dos estacionamentos brasileiros usa; mais regras para testar | Mais limites para acertar |

- **Escolha do Gustavo:** C, com a evolução futura de **regras dinâmicas** por região e por temporada.
- **Contexto de mercado:** não há lei federal sobre **Tolerância** ou cobrança por **Fração**; há leis estaduais e municipais, e várias foram derrubadas na Justiça. Uma lei paulista de 2016 (16.127), por exemplo, exigia **Frações** de 15 minutos de mesmo valor desde a primeira, o que não cabe no modelo C. É mais um motivo para a evolução das regras dinâmicas.

### D7: De quem é a **Tabela de preços**?
| Opção | Prós | Contras |
|---|---|---|
| A) De cada **Unidade** | Simples; já cobre a variação por região | Repetir a mesma tabela em muitas **Unidades** |
| B) Da **Empresa**, com exceção por **Unidade** | Menos repetição | Dois níveis para resolver e testar |

- **Escolha do Gustavo:** A.

### D8: Qual tabela vale quando o preço muda com o veículo dentro?
| Opção | Prós | Contras |
|---|---|---|
| A) A da entrada: a tabela é versionada e a **Estadia** guarda a versão | O **Cliente** paga o preço que estava anunciado quando entrou (CDC: informação prévia do preço); base para temporadas | Uma tabela a mais (as versões) |
| B) A da saída: uma tabela só, sobrescrita | Simples | O **Cliente** paga um preço que não viu ao entrar |

- **Escolha do Gustavo:** A (RN-09 e RN-10).
- **ADR:** [0008](../decisoes/0008-tabela-de-precos-versionada.md), junto com a D9.

### D9: Quanto preparar agora para as regras dinâmicas?
| Opção | Prós | Contras |
|---|---|---|
| A) Só o essencial: cálculo numa classe de domínio pura e tabelas versionadas | Sem abstração especulativa; o cálculo isolado já é o ponto de extensão | A *Strategy* precisará ser extraída quando a segunda regra chegar |
| B) Interface `PricingPolicy` já, com uma implementação | Pronta para novas regras | Abstração com uma implementação só (YAGNI) |
| C) Motor de regras configuráveis agora | Já atende região e temporada | Muito maior que o ciclo; regras ainda desconhecidas |

- **Escolha do Gustavo:** A.

### D10: O que é "dia" no **Teto diário**?
| Opção | Entrada 20h, saída 10h | Prós | Contras |
|---|---|---|---|
| A) Períodos de 24h a partir do **Check-in** | até R$ 50 | Padrão "diária de 24h"; justo; não depende de fuso | Nenhum relevante |
| B) Dia do calendário, virando à meia-noite | até R$ 100 | Simples de explicar | Cobra dois tetos por 14h; exige o fuso da **Unidade** |

- **Escolha do Gustavo:** A (RN-12).

### D11: Como representar o dinheiro?
| Opção | Prós | Contras |
|---|---|---|
| A) `BigDecimal` no Java e `numeric(10,2)` no Postgres | Exato, legível, padrão de mercado | Cuidados com escala e `compareTo` |
| B) Centavos em `long` | Rápido, sem escala | Tudo vira `1000`; a formatação se espalha |
| C) `double` | Nenhum | Erro de representação (`0.1 + 0.2`) |

- **Escolha do Gustavo:** A, com **duas casas e sem arredondamento** (RN-13). Ele considerou 4 casas, mas com 4 casas a tabela poderia ter R$ 3,3333 por **Fração** e o total precisaria ser arredondado para ser cobrado.
- **Simplificação do PDI, registrada de propósito:** num sistema real, desconto percentual, imposto, rateio ou preços com mais casas exigiriam uma regra de arredondamento explícita (modo, escala e em que momento arredondar). Aqui o valor é sempre uma soma exata de valores da tabela, então o problema não aparece.
- **ADR:** [0009](../decisoes/0009-dinheiro-com-duas-casas-sem-arredondamento.md), junto com a D32.

### D13: Como garantir uma **Estadia** aberta por placa?
| Opção | Prós | Contras |
|---|---|---|
| A) Só o service: consulta antes de gravar e responde `409` | A regra fica toda no Java, onde o Gustavo defende que ela deve estar | Corrida: dois **Check-ins** simultâneos podem passar os dois |
| B) O service valida e um índice único parcial é a rede de segurança | Mensagem boa no caso comum; o banco barra a corrida | A garantia final fica no banco |
| C) O service trava a **Unidade** (`SELECT ... FOR UPDATE`) antes de consultar | A regra continua no service, sem corrida | Os **Check-ins** da **Unidade** entram em fila |

- **Escopo:** por **Unidade**, não na **Empresa** inteira (a recomendação era a **Empresa** inteira, porque um carro não está em dois lugares). A mesma placa pode ter **Estadias** abertas em **Unidades** diferentes.
- **Escolha inicial do Gustavo:** A. Para ele, esse tipo de validação é responsabilidade da camada de service, não uma regra do banco.
- **Revista na revisão (2026-12-10): B.** A revisão mostrou que o cadastro de **Empresa** do plano 001 já faz exatamente B (`existsBySlug` no service e `uk_tenant_slug` no banco, com a violação traduzida para `409`), e que a opção A deixaria o projeto com duas regras diferentes para o mesmo problema. A regra continua no service; o índice é a segunda camada, só para a corrida. **ADR:** [0010](../decisoes/0010-concorrencia-no-check-in-e-no-checkout.md).
- **Experimento combinado:** na implementação, dois `curl` simultâneos com a mesma placa **antes** de criar o índice, para ver a duplicação acontecer; depois, o mesmo experimento com o índice, que passa a responder `409`. O resultado entra no registro do plano.

### D14: Marca e modelo no **Check-in**
| Opção | Prós | Contras |
|---|---|---|
| A) Opcionais, validados quando informados | **Check-in** rápido | Dado incompleto |
| B) Obrigatórios, do catálogo | Dado completo; o tipo do veículo sai do modelo | Um modelo fora do catálogo travaria o **Check-in** (resolvido pela D16) |
| C) Fora do ciclo | Ciclo menor | Perde o catálogo e o tipo derivado |

- **Escolha do Gustavo:** B (RN-04).

### D15: Onde fica o **Catálogo de veículos**?
| Opção | Prós | Contras |
|---|---|---|
| A) `cars.json` em memória, igual para todas as **Empresas** | Simples, versionado no git, sem banco | Mudar o catálogo exige uma nova versão da API |
| B) Uma tabela no banco de cada **Empresa** | Cada **Empresa** poderia acrescentar modelos | O mesmo catálogo duplicado em N bancos |
| C) Uma tabela no autenticador | Um catálogo só | O pool das **Empresas** não enxerga o autenticador; o **Check-in** precisaria das duas unidades de persistência |

- **Escolha do Gustavo:** A, com a cópia dos nomes na **Estadia** (RN-06).

### D23: De onde vem o horário?
- **Escolha do Gustavo:** sempre do servidor, por um `Clock` injetado, e **sempre em UTC** (JVM, Hibernate e `timestamptz`). Sem horário informado pelo **Operador** (RN-08).

### D24: Como impedir dois **Checkouts** da mesma **Estadia**?
O caso realista é o duplo clique no botão de encerrar. O Gustavo pediu referências e alternativas ao `@Version`, que era a recomendação inicial.

| Opção | O que a 2ª requisição recebe | Prós | Contras |
|---|---|---|---|
| A) Trava otimista (`@Version`) | `409` genérico de alteração concorrente | Padrão do JPA para pouca disputa; não trava nada | Detecta depois de calcular; a mensagem não diz o motivo de negócio |
| B) Update condicional (`UPDATE ... WHERE id = ? AND saida IS NULL`; zero linhas = já encerrada) | `409` "**Estadia** já encerrada" | Um comando atômico | A regra vai para o SQL; contorna o modelo de domínio |
| C) Trava pessimista (`SELECT ... FOR UPDATE`) | `409` "**Estadia** já encerrada", decidido pelo domínio | A regra fica no service com o dado atual; a linha já existe, então dá para travar | A 2ª requisição espera alguns milissegundos |
| D) Chave de idempotência | `200`, a mesma resposta da 1ª | Resolve o duplo clique na origem | Infraestrutura para guardar chaves; rascunho da IETF; não cobre dois **Operadores** |

- **Escolha do Gustavo:** C. A regra continua no service, coerente com a D13, e o banco só organiza a fila. A D fica como evolução futura.
- **ADR:** [0010](../decisoes/0010-concorrencia-no-check-in-e-no-checkout.md), junto com a D13 e a D30.

## 8. Riscos

| Risco | Impacto | Mitigação |
|---|---|---|
| Dois **Check-ins** simultâneos da mesma placa na mesma **Unidade** criam duas **Estadias** abertas | Médio: cobrança em dobro ou **Estadia** "fantasma" | Índice único parcial como segunda camada (D13); demonstrado com o experimento dos dois `curl` |
| A trava do **Checkout** demora porque a transação é longa ou travou | Médio: threads e conexões presas | Transação curta (lê, calcula e grava, sem chamadas externas) e `lock_timeout` de 3 s (D30) |
| Um valor fora do limite da coluna vira `500` | Baixo | Limites de validação (D32) |
| Com várias instâncias da API, relógios diferentes gravam a saída antes da entrada | Baixo hoje (uma instância só) | NTP na infraestrutura; correção para duração zero com `WARN` (D33) |
| Duas edições simultâneas da mesma **Unidade**: a segunda apaga a primeira sem aviso (*lost update*) | Baixo: edição rara, e o **Gestor** vê o resultado | Risco aceito (D34) |
| Fuso horário inconsistente entre JVM, Hibernate e banco desloca os horários | Alto: valores errados | Tudo em UTC (D23); `Instant` com `timestamptz`; teste que grava e lê um horário conhecido |
| Precisão diferente: o `Instant` tem nanossegundos e o `timestamptz` guarda microssegundos | Baixo: um limite como "15min00s" pode mudar de lado entre a memória e o banco | Horário truncado a segundos (D28) |
| Um valor decimal criado a partir de `double` ou comparado com `equals` | Médio: valores errados ou validações que falham | `BigDecimal` a partir de texto, `compareTo` nas comparações, testes com os valores da RN-12 |
| O catálogo não tem o modelo do veículo | Baixo | Modelos genéricos (D16) |
| O sistema cai e os **Check-ins** são registrados com atraso | Baixo: o **Cliente** paga menos | Risco operacional aceito; o horário é sempre o do servidor (RN-08) |
| A regra de cobrança não atende à lei de alguma cidade | Médio | Contexto registrado na D4; regras dinâmicas como evolução |
| Endpoints de **Empresa** sem autenticação | Alto fora de `dev` e `test` | Só respondem com o `X-Tenant-ID`, que só existe em `dev` e `test`; o ciclo de autenticação vem a seguir |

## 9. Perguntas em aberto

- Nenhuma. As três que ficaram do rascunho foram fechadas pelo Gustavo em 2026-12-10: consulta do catálogo (D26), placa fora dos logs (D27) e precisão de segundos (D28).

## 10. Referências

- [Vlad Mihalcea: Optimistic vs. Pessimistic Locking](https://vladmihalcea.com/optimistic-vs-pessimistic-locking)
- [Vlad Mihalcea: Optimistic locking with JPA and Hibernate](https://vladmihalcea.com/optimistic-locking-version-property-jpa-hibernate/)
- [Vlad Mihalcea: How to prevent lost updates in long conversations](https://vladmihalcea.com/preventing-lost-updates-in-long-conversations/)
- [Vlad Mihalcea: How to store date, time, and timestamps in UTC with JDBC and Hibernate](https://vladmihalcea.com/how-to-store-date-time-and-timestamps-in-utc-time-zone-with-jdbc-and-hibernate/)
- [Hibernate 7: Optimistic and pessimistic locking](https://docs.hibernate.org/orm/7.0/introduction/html_single/Hibernate_Introduction.html#optimistic-and-pessimistic-locking)
- [PostgreSQL 18: UPDATE (contagem de linhas afetadas)](https://postgresql.org/docs/18/sql-update.html)
- [PostgreSQL 18: Partial Indexes](https://www.postgresql.org/docs/18/indexes-partial.html)
- [OpenStack Cinder: API Races, Conditional Updates](https://docs.openstack.org/cinder/latest/contributor/api_conditional_updates.html)
- [thoughtbot: Inserting State Transitions in Postgres](https://thoughtbot.com/blog/inserting-state-transitions-in-postgres)
- [IETF: The Idempotency-Key HTTP Header Field (rascunho)](https://datatracker.ietf.org/doc/draft-ietf-httpapi-idempotency-key-header/)
- [ScyllaDB: trecho do *Designing Data-Intensive Applications* (cap. 8, "Unreliable Clocks")](https://scylladb.com/wp-content/uploads/ScyllaDB-Designing-Data-Intensive-Applications.pdf)
- [OpenTelemetry JS: PR #3327 (duração de span nunca negativa)](https://redirect.github.com/open-telemetry/opentelemetry-js/pull/3327)
- [OneUptime: timestamps de spans e diferença de relógio entre containers](https://oneuptime.com/blog/post/2026-02-06-fix-incorrect-span-timestamps-clock-skew/markdown)
- [PostgreSQL 15: funções de data e hora (`now`, `clock_timestamp`)](https://www.postgresql.org/docs/15/functions-datetime.html)
- [ALESP: Lei 16.127/2016 (cobrança por frações em SP)](https://www.al.sp.gov.br/repositorio/legislacao/lei/2016/compilacao-lei-16127-04.02.2016.html)
- [Migalhas: lei de SP que obriga cobrança a cada 15 minutos é inconstitucional](https://www.migalhas.com.br/quentes/248035/lei-de-sp-que-obriga-cobranca-de-estacionamento-a-cada-15-minutos-e-inconstitucional)
- [Migalhas: TJ/SC, é inconstitucional cobrança de estacionamento a cada 15 minutos](https://www.migalhas.com.br/quentes/351905/tj-sc-e-inconstitucional-cobranca-de-estacionamento-a-cada-15-minutos)

## 11. Revisão

**Data:** 2026-12-10

**Checklist:**
| Item | Resultado |
|---|---|
| Objetivo e escopo | OK: claro, cabe num ciclo, com o que fica fora listado |
| Regras de negócio | Atenção, resolvido: espera infinita na trava do **Checkout** (D30, RN-14), saída antes da entrada com relógios diferentes (D33, RN-18), nome e endereço da **Unidade** (D31, RN-16 e RN-17) |
| Isolamento entre Empresas | Atenção, resolvido: a análise dizia que o id de uma **Unidade** de outra **Empresa** "não existe", o que só valeria com ids únicos entre **Empresas**; com `bigint` (D29), o texto foi corrigido |
| Segurança | Atenção, resolvido: um valor gigante na tabela estourava a coluna e virava `500` (D32) |
| Logs e observabilidade | OK: `tenant`, `requestId`, ids da **Unidade** e da **Estadia**, sem a placa (D27) |
| Decisões | Problema, resolvido: a D13 (só o service) contradizia o cadastro de **Empresa** do plano 001, que já usa duas camadas para o slug e o CNPJ; o Gustavo mudou para duas camadas ([0010](../decisoes/0010-concorrencia-no-check-in-e-no-checkout.md)) |
| Consistência | Problema, resolvido: o mesmo achado da D13 |
| Aprendizado | OK, com acréscimos: `lock_timeout`, erro `23505` e índice de expressão, relógios pouco confiáveis (*clock skew*) |

**Principais mudanças:**
1. **Check-in em duas camadas** (D13 revista): o service consulta, o índice único parcial barra a corrida. O experimento com `curl` passa a mostrar o bug antes do índice e a correção depois.
2. **Ids `bigint`**, por escolha do Gustavo (a recomendação era UUID v7), com as consequências registradas na D29.
3. **Novas regras:** espera máxima de 3 s no **Checkout**, nome da **Unidade** único sem diferenciar maiúsculas, cidade e UF em campos próprios (pensando em relatórios de cobrança por estado), limites de valores e duração nunca negativa.
4. O Gustavo pediu referências antes de decidir a D24 (trava) e a D33 (relógios); ambas estão na seção 10.

**ADRs criados:** 0008 (**Tabela de preços** versionada), 0009 (dinheiro com duas casas, sem arredondamento) e 0010 (concorrência no **Check-in** e no **Checkout**). As demais decisões não atendem aos três critérios de ADR e ficam registradas só nesta análise.
