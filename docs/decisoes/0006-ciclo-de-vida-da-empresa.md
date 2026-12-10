# 0006: Ciclo de vida da Empresa com transições fechadas e travamento otimista

- **Status:** aceito
- **Data:** 2026-12-03
- **Decidido por:** Gustavo
- **Análise de origem:** [001](../analises/001-multi-tenant.md)
- **Complementado por:** [0007](0007-empresa-presa-em-provisionamento.md) (Empresa presa em `PROVISIONING`)

## Contexto e problema
Uma **Empresa** passa por provisionamento, pode falhar, ser suspensa e ser reativada. Era preciso definir quais transições de status são permitidas, como evitar que duas alterações simultâneas se sobrescrevam e como tratar falhas técnicas temporárias. Durante a análise, foi proposto permitir suspender uma **Empresa** ainda em provisionamento (para o caso de ter sido criada por engano).

## Fatores de decisão
- O provisionamento é síncrono e dura poucos segundos.
- Uma suspensão não pode ser desfeita em silêncio por outra operação (condição de corrida).
- Uma decisão de negócio (suspender) não pode se misturar com uma falha técnica passageira.
- É preciso saber quando e por que uma **Empresa** mudou de status.

## Opções consideradas
1. Transições fechadas, sem suspender em `PROVISIONING`; travamento otimista; "indisponível" só em memória
2. Permitir `PROVISIONING → SUSPENDED`, conferindo o status ao fim do provisionamento
3. Gravar "indisponível" como status no cadastro

## Decisão
Escolhida: **opção 1**.

```
PROVISIONING ──► ACTIVE ◄──► SUSPENDED
      │   ▲                     ▲
      ▼   │ (reprocessar)       │
    FAILED ─────────────────────┘
```

- Só uma **Empresa** `ACTIVE` atende requisições. Qualquer transição fora do diagrama responde `409`.
- `FAILED → SUSPENDED` existe para desistir de uma **Empresa** cujo provisionamento falhou.
  - **Complementado na T4.1 (2026-12-09):** desistir é definitivo. Uma **Empresa** que chegou a `SUSPENDED` vinda de `FAILED` nunca teve banco pronto e **não pode ser reativada** (`409`). Só volta a `ACTIVE` quem já foi provisionada (tem a senha do banco). O slug e o CNPJ dela ficam reservados até existir a exclusão definitiva.
- **Travamento otimista** (`@Version`) em toda mudança de status.
- **Histórico de status** (`tenant_status_history`): status anterior, novo, data e motivo. O motivo é obrigatório na suspensão. Quem fez a mudança será registrado a partir do ciclo de autenticação.
- **"Indisponível"** (migração falhou, banco fora do ar) é um estado **só em memória** da instância. A **Empresa** continua `ACTIVE` no cadastro, e a API tenta de novo na próxima inicialização.
  - **Refinado na T3.3b e na T3.4 (2026-12-09):** marcam a **Empresa** como indisponível a migration que falha na subida e a verificação de integridade (o banco diz ser de outra **Empresa**). O banco fora do ar **não** marca: cada requisição tenta de novo e responde `503` enquanto ele não volta, e a **Empresa** volta sozinha, sem reiniciar.

### Consequências
- **Boas:** não há condição de corrida entre o provisionamento e a suspensão; alterações simultâneas são detectadas; há histórico para auditoria; problemas técnicos não viram decisões de negócio.
- **Ruins (e como lidamos com elas):**
  - Uma **Empresa** criada por engano precisa terminar o provisionamento (segundos) antes de ser suspensa. É aceito. A exclusão definitiva fica para um ciclo futuro.
  - O estado "indisponível" não é compartilhado entre instâncias: cada uma descobre o problema sozinha.

## Prós e contras das opções
### Transições fechadas + travamento otimista + indisponível em memória
- Bom, porque é simples, sem corrida e auditável.
- Ruim, porque não dá para suspender durante os segundos de provisionamento.

### Suspender durante o provisionamento
- Bom, porque atende de imediato o caso "criei por engano".
- Ruim, porque exige uma conferência extra para não gravar `ACTIVE` por cima de `SUSPENDED`, e tudo isso para uma janela de segundos.

### "Indisponível" gravado no cadastro
- Bom, porque fica visível para todas as instâncias.
- Ruim, porque mistura uma falha técnica com uma decisão de negócio, e alguém precisa lembrar de reverter.

## Referências
- [Hibernate: Optimistic locking (@Version)](https://docs.hibernate.org/orm/7.0/introduction/html_single/Hibernate_Introduction.html#optimistic-and-pessimistic-locking)
