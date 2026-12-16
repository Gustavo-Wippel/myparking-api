# 0023: Guardar a Ocupação num contador por Unidade e tipo, travado no Check-in e no Checkout

- **Status:** aceito
- **Data:** 2026-12-15
- **Decidido por:** Gustavo
- **Análise de origem:** [005](../analises/005-robustez-multi-tenant-e-capacidade.md) (D5 a D12, D18, D19; achado D1 da [revisão 001](../revisoes/001-revisao-geral.md))
- **Estende:** [0010](0010-concorrencia-no-check-in-e-no-checkout.md) (a mesma trava pessimista do Checkout, agora no contador)

## Contexto e problema
A **Unidade** não tinha **Capacidade**: o **Check-in** nunca recusava por lotação. A **Capacidade** passa a ser definida por tipo de veículo e acompanhada de uma **Política de lotação** (recusar, ou permitir acima da **Capacidade**). Para saber se a **Unidade** está lotada, é preciso conhecer a **Ocupação**, e o Gustavo pediu que ela fique guardada e seja atualizada a cada **Check-in** e **Checkout**. Um contador tem a corrida de "consulta, depois grava": dois **Check-ins** leem "39 de 40" e a **Unidade** fica com 41.

## Fatores de decisão
- "Regra no banco não existe" (Gustavo; ADR 0010): o domínio decide, e o banco só garante o que o service não consegue sozinho.
- O projeto resolve a mesma classe de problema do mesmo jeito: o **Checkout** já usa trava pessimista e regra no domínio.
- **Check-ins** de tipos diferentes não deveriam se esperar, e editar o endereço da **Unidade** não deveria disputar com o **Check-in**.
- "Tabelas bem definidas" (Gustavo).

## Opções consideradas
**Onde moram a Capacidade e a Ocupação (D18):**
1. Quatro colunas na `unit`
2. Tabela `unit_capacity`, uma linha por **Unidade** e tipo

**Como a Ocupação muda sem corrida (D19):**
1. `UPDATE` condicional (`... WHERE occupancy < capacity`)
2. Trava pessimista na linha e regra no domínio
3. Sem contador: contar as **Estadias** em aberto na hora, travando a **Unidade**

## Decisão
Escolhidas: **tabela `unit_capacity`** e **trava pessimista com regra no domínio**.

- `unit_capacity (unit_id, vehicle_type, capacity, occupancy)`, com `CHECK` de não negativos (a última linha de defesa); o cadastro da **Unidade** cria uma linha por tipo, na mesma transação. A **Política de lotação** (`over_capacity_allowed`) fica na `unit`, porque é configuração da **Unidade** e não muda a cada **Check-in**.
- **Check-in:** depois das checagens que já existem (a placa em aberto vem antes, RN-04 da análise), lê a linha do tipo com `PESSIMISTIC_WRITE` e o mesmo `lock_timeout` de 3 s do **Checkout**; o domínio ocupa a **Vaga** ou recusa com `409 UNIT_FULL`, conforme a política. O *dirty checking* grava no *commit*, junto com a **Estadia**.
- **Checkout:** depois de travar a **Estadia**, trava a linha do tipo e libera a **Vaga**.
- **Edição da Unidade:** a **Capacidade** só é validada se mudou; diminuir para baixo da **Ocupação** responde `409 CAPACITY_BELOW_OCCUPANCY`. A edição trava as mesmas linhas, para não correr com um **Check-in**.
- Um teste de invariante confere que a **Ocupação** é igual à contagem das **Estadias** em aberto depois de **Check-ins** e **Checkouts** simultâneos.

### Consequências
- **Boas:** a leitura das **Vagas** é direta (sem contar **Estadias**); carro e moto não se esperam; a regra fica no domínio, como no **Checkout**.
- **Ruins (e como lidamos com elas):**
  - A **Ocupação** é um dado derivado guardado: pode divergir das **Estadias** se algum caminho mudar uma sem o outro. Mitigação: o mesmo service e a mesma transação, `CHECK` de não negativos e o teste de invariante.
  - Os **Check-ins** do mesmo tipo na mesma **Unidade** entram em fila (milissegundos por **Check-in**).
  - O **Check-in** trava o contador e depois grava a **Estadia**; o **Checkout** trava a **Estadia** e depois o contador. Com a mesma placa nos dois ao mesmo tempo, um *deadlock* é possível em tese; a checagem da placa em aberto vem antes da trava e responde `409` antes, e o Postgres detecta e aborta um *deadlock* (`40P01`) se ele acontecer.

## Prós e contras das opções
### Colunas na unit
- Bom, porque a leitura não precisa de junção.
- Ruim, porque a trava pega a **Unidade** inteira: moto espera carro, e a edição disputa com o **Check-in**.

### Tabela unit_capacity (escolhida)
- Bom, porque a trava é por tipo e um tipo novo é uma linha.
- Ruim, porque são uma junção para ler e três gravações no cadastro.

### UPDATE condicional
- Bom, porque é um comando atômico, sem leitura antes.
- Ruim, porque a regra vai para o SQL e contorna o domínio, o mesmo motivo de o ADR 0010 recusá-lo no **Checkout**.

### Trava pessimista e regra no domínio (escolhida)
- Bom, porque é coerente com o **Checkout** e a mensagem de negócio sai do domínio.
- Ruim, porque é uma leitura a mais e uma fila por tipo.

### Contar na hora
- Bom, porque nunca diverge: não há dado duplicado.
- Ruim, porque não é o que o Gustavo pediu, a contagem cresce com o pátio e todos os **Check-ins** da **Unidade** entram em fila.

## Referências
- [PostgreSQL 17: Explicit Locking (`FOR UPDATE`, *deadlocks*)](https://www.postgresql.org/docs/17/explicit-locking.html)
- [Hibernate 7: Optimistic and pessimistic locking](https://docs.hibernate.org/orm/7.0/introduction/html_single/Hibernate_Introduction.html#optimistic-and-pessimistic-locking)
- [Vlad Mihalcea: Optimistic vs. Pessimistic Locking](https://vladmihalcea.com/optimistic-vs-pessimistic-locking)
