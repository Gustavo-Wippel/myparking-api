# 0007: Empresa presa em provisionamento: reprocessamento manual com intervalo mínimo

- **Status:** aceito
- **Data:** 2026-12-09
- **Decidido por:** Gustavo
- **Complementa:** [0006](0006-ciclo-de-vida-da-empresa.md)
- **Plano de origem:** [001](../planos/001-multi-tenant.md), T2.6

## Contexto e problema
O cadastro grava `PROVISIONING` numa transação, provisiona sem transação (segundos) e grava `ACTIVE` ou `FAILED` noutra. Se a API cair entre as duas, a **Empresa** fica em `PROVISIONING` para sempre: o ADR 0006 só permite reprocessar uma `FAILED`. Era preciso uma saída que não arriscasse duas tentativas simultâneas de provisionamento, porque cada tentativa define uma senha nova no login da **Empresa**, e a senha guardada no cadastro deixaria de abrir o banco.

## Fatores de decisão
- Uma `PROVISIONING` recente pode estar em andamento (nesta ou noutra instância).
- Uma conexão com o servidor das **Empresas** sem limite de tempo pode esperar para sempre (o `socketTimeout` padrão do driver é infinito).
- O comportamento deve ser visível e decidido por uma pessoa, sem efeitos escondidos na inicialização.
- Usar só transições que o ADR 0006 já tem.

## Opções consideradas
1. Recuperação automática na inicialização: a API marca como `FAILED` as `PROVISIONING` antigas
2. A mesma recuperação, também periódica (`@Scheduled`)
3. Reprocessamento manual que aceita `PROVISIONING` parada há mais que um intervalo mínimo

## Decisão
Escolhida: **opção 3**. A opção 1 chegou a ser implementada na T2.6 e foi retirada: se a API volta em menos que o intervalo (o comum com reinício automático), a **Empresa** fica presa até a próxima inicialização.

- `POST /platform/tenants/{id}/reprocess` aceita `FAILED` e também `PROVISIONING` sem mudança há mais que `myparking.provisioning.stale-after` (padrão 10 minutos). Nesse caso, grava `PROVISIONING → FAILED` (motivo "Provisionamento interrompido...") e `FAILED → PROVISIONING` na mesma transação, e reprocessa.
- `PROVISIONING` recente responde `409 TENANT_STATUS_CONFLICT`, com o instante a partir do qual o reprocessamento é aceito.
- O admin encontra as **Empresas** paradas pela lista (`GET /platform/tenants?status=PROVISIONING`).
- Três proteções contra duas tentativas simultâneas:
  1. `connectTimeout=10` e `socketTimeout=60` (segundos) na conexão do provisionador e do Flyway das **Empresas**: nenhuma tentativa dura indefinidamente.
  2. `stale-after` com mínimo de 5 minutos: com menos, a API não sobe.
  3. A gravação do resultado só acontece se a `version` da **Empresa** ainda for a do início da tentativa. Senão, o resultado é descartado e a resposta é `409`. Essa é a proteção que vale mesmo com o intervalo mal configurado.

### Consequências
- **Boas:** nenhuma transição nova no diagrama do ADR 0006; nenhum comportamento automático na inicialização; a senha guardada nunca diverge da senha do banco.
- **Ruins (e como lidamos com elas):**
  - Uma **Empresa** interrompida espera, no mínimo, `stale-after` e uma ação do admin. É aceito: o caso é raro e fica visível na lista.
  - Um provisionamento lento de verdade (mais de 1 minuto por comando) falha por timeout. É aceito: o reprocessamento resolve.

## Prós e contras das opções
### Recuperação na inicialização
- Bom, porque é automática.
- Ruim, porque só age quando a API reinicia e já passou do intervalo; esconde uma mudança de status num processo de inicialização.

### Recuperação periódica
- Bom, porque não depende de reiniciar.
- Ruim, porque acrescenta um agendador e continua sendo uma mudança de status sem decisão humana.

### Reprocessamento manual com intervalo mínimo
- Bom, porque é explícito, auditável (duas linhas de histórico) e reaproveita o endpoint que já existe.
- Ruim, porque depende de alguém olhar a lista.

## Referências
- [PostgreSQL JDBC: connection parameters (`connectTimeout`, `socketTimeout`)](https://jdbc.postgresql.org/documentation/use/#connection-parameters)
- [Hibernate: Optimistic locking (@Version)](https://docs.hibernate.org/orm/7.0/introduction/html_single/Hibernate_Introduction.html#optimistic-and-pessimistic-locking)
