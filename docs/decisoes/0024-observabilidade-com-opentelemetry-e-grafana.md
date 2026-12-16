# 0024: Usar OpenTelemetry (OTLP) com o Grafana LGTM para logs, traces e métricas

- **Status:** aceito
- **Data:** 2026-12-16
- **Decidido por:** Gustavo
- **Análise de origem:** [006](../analises/006-observabilidade-com-grafana.md) (D1, D3, D7, D8 e D11)

## Contexto e problema
Os logs da API só existem no console, e para investigar um erro é preciso procurar o `requestId` no terminal. Não há traces, que mostrariam o tempo de cada etapa, nem métricas por **Empresa**. A equipe da plataforma precisa de um lugar onde, a partir do **Id da requisição**, veja os logs e a cascata da requisição e acompanhe a saúde de cada **Empresa**, como num APM (Dynatrace, Datadog).

## Fatores de decisão
- Ser o padrão de mercado e não amarrar a API a um fornecedor.
- Ligar os três sinais: do log para o trace, do trace para os logs.
- Pouco código próprio e nenhuma mudança no front.
- Rodar no `docker-compose` do `dev` para a apresentação do PDI.
- Não deixar dados pessoais nem a cardinalidade fugirem do controle.

## Opções consideradas
1. OpenTelemetry na API, enviando por OTLP para a imagem `grafana/otel-lgtm` (Collector, Loki, Tempo, Prometheus e Grafana)
2. Uma tela de logs própria, com os logs gravados numa tabela do Postgres
3. Híbrido: uma tela própria que consulta o Loki pela HTTP API

## Decisão
Escolhida: **opção 1**, porque é o padrão aberto do mercado e entrega os três sinais ligados quase sem código.

- **Sinais:** logs, traces e as métricas automáticas (HTTP, JVM e HikariCP). As métricas de negócio ficam para depois.
- **Logs:** vão direto por OTLP, pelo appender do OpenTelemetry no Logback, porque a API roda fora do Docker (`mvnw`). O console não muda: JSON ECS fora do `dev` e texto no `dev`.
- **Onde roda:** o `grafana/otel-lgtm` só no `docker-compose` do `dev`, com volume, login vindo do `.env`, sem acesso anônimo e com as portas presas ao `127.0.0.1`. Fora do `dev`, a API só tem o endereço OTLP configurável por variável de ambiente.
- **Regra de cardinalidade** (é uma restrição que não aparece no código):
  - o `tenant` entra nos spans e como rótulo das métricas HTTP. Ele vem só da **Empresa** do JWT assinado, por isso os valores são limitados;
  - o id do **Usuário** entra só nos logs e nos spans, **nunca** como rótulo de métrica;
  - no Loki, `traceId`, `requestId`, `tenant` e `user` são *structured metadata*, não *index labels*.

### Consequências
- **Boas:**
  - Trocar o Grafana por outro APM muda só o endereço OTLP.
  - O dashboard por **Empresa** mostra o multi-tenant na apresentação.
  - O Grafana fora do ar não afeta a API, porque o envio é assíncrono, em lotes, e descarta o excesso.
- **Ruins (e como lidamos com elas):**
  - **O login do Grafana não é o nosso JWT.** O acesso fica restrito à equipe da plataforma pela RN-01 e pelas portas locais.
  - **A imagem `otel-lgtm` é só para dev e demonstração.** Uma stack de produção fica fora do escopo.
  - **O starter do OpenTelemetry puxa dependências alpha.** As versões ficam fixas.
  - **Os pools das Empresas são criados à mão.** As métricas deles precisam ser ligadas no `TenantDataSourceFactory` e removidas quando o pool é despejado (complementa o [0022](0022-pools-em-cache-e-limite-por-instancia.md)).

## Prós e contras das opções
### OpenTelemetry + Grafana LGTM
- Bom, porque é o padrão da CNCF, e o mesmo OTLP serve ao Dynatrace, ao Datadog e ao Grafana.
- Bom, porque logs, traces e métricas ficam ligados pelo `traceId`.
- Ruim, porque a autorização do Grafana é separada da nossa.

### Tela de logs própria
- Bom, porque a autorização seria o nosso JWT.
- Ruim, porque reinventa a roda e faz um `INSERT` por linha de log.
- Ruim, porque o `DBAppender` saiu do Logback.
- Ruim, porque teria só logs, sem traces nem métricas.

### Tela própria consultando o Loki
- Bom, porque junta o armazenamento de mercado com a nossa autorização.
- Ruim, porque tem mais peças, risco de LogQL injection e toda a infraestrutura da opção 1. Fica como evolução possível.

## Referências
- [OpenTelemetry com o Spring Boot (blog do Spring)](https://spring.io/blog/2025/11/18/opentelemetry-with-spring-boot/)
- [Spring Boot: Observability](https://docs.spring.io/spring-boot/4.1/reference/actuator/observability.html)
- [Grafana: docker-otel-lgtm](https://grafana.com/docs/opentelemetry/docker-lgtm/)
- [Loki: envio por OpenTelemetry (labels e structured metadata)](https://grafana.com/docs/loki/latest/send-data/otel/)
