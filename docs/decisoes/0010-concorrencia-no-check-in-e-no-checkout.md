# 0010: Concorrência no Check-in (duas camadas) e no Checkout (trava pessimista)

- **Status:** aceito
- **Data:** 2026-12-10
- **Decidido por:** Gustavo
- **Análise de origem:** [002](../analises/002-check-in-checkout.md) (D13, D24, D30, RN-07, RN-14, RN-16)
- **Estendido por:** [0023](0023-capacidade-com-contador-por-tipo.md) (a trava pessimista do Checkout também guarda o contador de **Vagas**, no Check-in e no Checkout)

## Contexto e problema
Duas requisições iguais podem chegar juntas: o caso realista é o duplo clique no front. No **Check-in**, as duas podem abrir duas **Estadias** para a mesma placa na mesma **Unidade**; no **Checkout**, as duas podem encerrar a mesma **Estadia**, a segunda sobrescrevendo a primeira. Uma consulta seguida de uma gravação não basta: pelo MVCC do Postgres, quem lê não espera quem escreve, e as duas consultas veem "pode".

## Fatores de decisão
- Para o Gustavo, **as regras de negócio moram no service**, e não no banco.
- O projeto deve resolver o mesmo problema do mesmo jeito: o cadastro de **Empresa** (plano 001) já trata o slug e o CNPJ duplicados em duas camadas.
- A segunda requisição deve receber uma resposta de negócio clara, não um erro genérico.
- Threads e conexões (5 por **Empresa**) não podem ficar presas esperando.

## Opções consideradas
**Check-in (nada existe ainda para travar):**
1. Só o service: consulta antes de gravar
2. O service consulta e um índice único parcial barra a corrida (duas camadas)
3. O service trava a linha da **Unidade** (`SELECT ... FOR UPDATE`) antes de consultar

**Checkout (a linha da Estadia já existe):**
1. Trava otimista (`@Version`)
2. Update condicional (`UPDATE ... WHERE saida IS NULL`, zero linhas = já encerrada)
3. Trava pessimista (`SELECT ... FOR UPDATE`) e a regra no service
4. Chave de idempotência (`Idempotency-Key`)

## Decisão
**Check-in: opção 2, duas camadas.** O service consulta e responde `409` com mensagem clara no caso comum; o índice único parcial (`unidade` + `placa`, só para **Estadias** em aberto) barra a corrida, e o service traduz a violação (`23505`) para o mesmo `409`. O mesmo vale para o nome da **Unidade** (índice único sobre `lower(nome)`).
- O Gustavo escolheu primeiro a opção 1. A revisão mostrou que o cadastro de **Empresa** já usa duas camadas, e ele mudou para a 2, para o projeto ter uma regra só.
- **Experimento combinado:** dois `curl` simultâneos com a mesma placa antes do índice (para ver a duplicação) e depois dele (`409`).

**Checkout: opção 3, trava pessimista.** O service lê a **Estadia** com `PESSIMISTIC_WRITE`; a segunda requisição espera a primeira terminar, lê a **Estadia** já encerrada e o domínio a recusa com `409` ("**Estadia** já encerrada"). A espera tem limite de 3 segundos (`lock_timeout`); estourou, `409` ("**Estadia** em processamento, tente novamente") e `WARN`.

### Consequências
- **Boas:** a regra de negócio fica no service nos dois casos; o banco só garante o que o service não consegue garantir sozinho (a corrida); a resposta é sempre de negócio; o padrão é o mesmo do plano 001.
- **Ruins (e como lidamos com elas):**
  - A regra "uma **Estadia** aberta por placa" aparece em dois lugares (service e índice): a migration documenta que o índice é a segunda camada, como na `uk_tenant_slug`.
  - O **Checkout** segura uma trava durante a transação: ela é curta (lê, calcula em memória, grava), e o `lock_timeout` limita a espera.
  - O duplo clique ainda mostra um `409` ao usuário: a chave de idempotência fica como evolução para o front.

## Prós e contras das opções
### Check-in: só o service
- Bom, porque a regra fica num lugar só.
- Ruim, porque dois **Check-ins** simultâneos passam os dois (cobrança em dobro).
- Ruim, porque contradiz o que o plano 001 faz com o slug e o CNPJ.

### Check-in: duas camadas (escolhida)
- Bom, porque mensagem boa no caso comum e nenhuma duplicidade na corrida.
- Ruim, porque a regra aparece também no banco.

### Check-in: travar a Unidade
- Bom, porque sem índice e sem corrida.
- Ruim, porque todos os **Check-ins** da **Unidade** entram em fila, mesmo de placas diferentes.

### Checkout: trava otimista (@Version)
- Bom, porque é o padrão do JPA para pouca disputa e não trava nada.
- Ruim, porque detecta o conflito depois do cálculo e responde um `409` genérico, sem o motivo de negócio.

### Checkout: update condicional
- Bom, porque é um comando atômico, sem coluna extra.
- Ruim, porque a regra "só encerra se aberta" vai para o SQL e contorna o modelo de domínio.

### Checkout: trava pessimista (escolhida)
- Bom, porque o domínio decide com o dado atual e a mensagem é de negócio.
- Ruim, porque a segunda requisição espera (milissegundos) e a trava exige transação curta.

### Checkout: chave de idempotência
- Bom, porque o usuário nem vê erro: recebe a mesma resposta da primeira.
- Ruim, porque exige guardar chaves, ainda é um rascunho da IETF e não cobre dois **Operadores** diferentes.

## Referências
- [Vlad Mihalcea: Optimistic vs. Pessimistic Locking](https://vladmihalcea.com/optimistic-vs-pessimistic-locking)
- [Hibernate 7: Optimistic and pessimistic locking](https://docs.hibernate.org/orm/7.0/introduction/html_single/Hibernate_Introduction.html#optimistic-and-pessimistic-locking)
- [PostgreSQL 18: Partial Indexes](https://www.postgresql.org/docs/18/indexes-partial.html)
- [PostgreSQL 18: UPDATE](https://postgresql.org/docs/18/sql-update.html)
- [IETF: The Idempotency-Key HTTP Header Field (rascunho)](https://datatracker.ietf.org/doc/draft-ietf-httpapi-idempotency-key-header/)
