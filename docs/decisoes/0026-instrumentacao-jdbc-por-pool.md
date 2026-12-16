# 0026: Instrumentar o SQL em cada pool, e não pelo proxy automático do starter

- **Status:** aceito
- **Data:** 2026-12-16
- **Decidido por:** Gustavo
- **Análise de origem:** [006](../analises/006-observabilidade-com-grafana.md) (D4; achado 2 da revisão)

## Contexto e problema
Para cada consulta SQL aparecer como uma etapa da cascata, usamos o `datasource-micrometer`, que põe um proxy na frente do `DataSource`. O starter dele faz isso sozinho em **todo bean `DataSource`**. Na nossa API, um desses beans é o `TenantRoutingDataSource`, o roteador que escolhe o pool de cada **Empresa**. Ele é injetado pela classe concreta em `TenantDataSourceConfig`. Os pools das **Empresas** não são beans: são criados à mão no `TenantDataSourceFactory`.

## Fatores de decisão
- A API precisa subir: o proxy não pode trocar um bean injetado pela classe concreta.
- O span de SQL deve dizer em qual pool, ou seja, em qual **Empresa**, a consulta rodou (RF-04).
- O roteamento por **Empresa** (ADR 0001, 0002 e 0022) não pode mudar de comportamento.

## Opções consideradas
1. O proxy automático do starter em todos os beans `DataSource`
2. O proxy manual em cada pool, com o automático desligado
3. Nenhuma instrumentação de SQL

## Decisão
Escolhida: **opção 2**. O proxy entra em três lugares:
- em cada pool de **Empresa**, no `TenantDataSourceFactory`;
- no bean do autenticador;
- no bean do provisionador.

O automático do starter fica desligado.

- Os spans saem com o nome do pool (`tenant-<slug>`, ou o do autenticador ou do provisionador).
- Os spans levam o texto da consulta com `?`, nunca os valores (RN-02).
- O roteador continua sendo o mesmo objeto, sem proxy.

### Consequências
- **Boas:**
  - Cada consulta mostra a **Empresa** dela na cascata.
  - O roteador e a injeção pela classe concreta ficam intactos.
  - É a mesma solução do OpenTelemetry, que passou a excluir os `AbstractRoutingDataSource` do proxy automático.
- **Ruins (e como lidamos com elas):**
  - **Configuração própria em vez do automático.** Fica num lugar só, com teste de subida.
  - **O proxy do provisionador precisa deixar o `unwrap(PGConnection.class)` funcionar**, porque é por ele que a senha é definida em hash. Um teste cobre o provisionamento com o proxy ligado.
  - **A versão mais nova da biblioteca (2.3.1) depende do Boot 4.1, e estamos no 4.0.8.** A versão compatível é escolhida no plano.

## Prós e contras das opções
### Proxy automático do starter
- Bom, porque não exige código.
- Ruim, porque troca o `TenantRoutingDataSource` por um proxy, e a injeção pela classe concreta falha: a API não sobe.
- Ruim, porque, na frente do roteador, o span diria "tenantDataSource", e não a **Empresa**.

### Proxy manual em cada pool (escolhida)
- Bom, porque o proxy fica onde a conexão já sabe de qual **Empresa** é.
- Ruim, porque é configuração nossa, que precisa acompanhar novas versões da biblioteca.

### Sem instrumentação de SQL
- Bom, porque não traz nada de novo.
- Ruim, porque a cascata teria um nível só e não mostraria onde o tempo é gasto.

## Referências
- [datasource-micrometer](https://jdbc-observations.github.io/datasource-micrometer/docs/current/docs/html/)
- [datasource-micrometer-spring-boot 2.3.1 (Maven Central)](https://central.sonatype.com/artifact/net.ttddyy.observation/datasource-micrometer-spring-boot/2.3.1)
- [OpenTelemetry: proxy de `DataSource` envolvendo um `AbstractRoutingDataSource` (PR #13054)](https://redirect.github.com/open-telemetry/opentelemetry-java-instrumentation/pull/13054)
