# 0027: Medir a latência HTTP em seis faixas fixas, e não em faixas automáticas

- **Status:** aceito
- **Data:** 2026-12-16
- **Decidido por:** Gustavo
- **Análise de origem:** [006](../analises/006-observabilidade-com-grafana.md) (D5, o dashboard RED por **Empresa**); surgiu na T4.1 do [plano 006](../planos/006-observabilidade-com-grafana.md). Complementa a regra de cardinalidade do [0024](0024-observabilidade-com-opentelemetry-e-grafana.md).

## Contexto e problema
O dashboard da T4.1 mostra a latência p50/p95/p99 por **Empresa**. A métrica `http.server.requests` só levava a contagem e a soma dos tempos: dá a média, mas não os percentis. Para o Prometheus calcular um percentil que vale para várias instâncias (`histogram_quantile`), a API precisa contar as requisições em faixas de tempo (*buckets*). Cada faixa vira uma série a mais, multiplicada pelos rótulos da métrica, e um deles é o `tenant` (ADR 0024).

## Fatores de decisão
- O p50/p95/p99 por **Empresa** no dashboard (RF-06 da análise 006).
- A regra de cardinalidade do 0024: o número de séries cresce com o número de **Empresas** e precisa ficar sob controle.
- O percentil precisa ser somável entre instâncias (ADR 0022: N instâncias da API).

## Opções consideradas
1. Faixas automáticas do Micrometer (`percentiles-histogram`)
2. Seis faixas fixas (`slo`): 50 ms, 100 ms, 250 ms, 500 ms, 1 s e 2,5 s
3. Só a média (soma ÷ contagem), sem faixas

## Decisão
Escolhida: **Opção 2**, porque entrega os percentis com um custo previsível: cada combinação de rota, método e status ganha 7 séries (as 6 faixas e o `+Inf`), e não 51. As faixas também servem de indicador de SLO: "a % das requisições abaixo de 250 ms" é uma conta direta no PromQL.

Exemplo de custo, com 40 combinações de rota, método e status por **Empresa**:

| | Séries por Empresa | Com 1.000 Empresas |
|---|---|---|
| Faixas automáticas (5 ms a 10 s) | 40 × 51 ≈ 2.000 | ≈ 2 milhões |
| **Seis faixas fixas** | 40 × 7 = 280 | 280 mil |
| Só a média | 40 × 2 = 80 | 80 mil |

### Consequências
- **Boas:**
  - p50/p95/p99 por **Empresa** e somados entre instâncias, pelo `histogram_quantile`.
  - Um indicador de SLO pronto para o dashboard.
- **Ruins (e como lidamos com elas):**
  - **O percentil é aproximado entre uma faixa e outra.** O Prometheus interpola dentro da faixa: um p95 de "180 ms" quer dizer "entre 100 e 250 ms". O dashboard diz isso no painel. Nas fronteiras (por exemplo, "abaixo de 250 ms") a conta é exata.
  - **Acima de 2,5 s, nada se distingue.** Uma requisição de 3 s e uma de 30 s caem no `+Inf`; o histograma mostra "acima de 2,5 s", e a cascata no Tempo mostra quanto. Os tempos máximos da API (os 5 s de espera do pool, os do SMTP) ficam acima disso, e o trace cobre esses casos.
  - **As faixas são uma escolha.** Mudá-las é uma linha no `application.yaml`, mas as séries antigas não se comparam com as novas.

## Prós e contras das opções
### Opção 1: faixas automáticas
- Bom, porque o percentil é preciso e ninguém escolhe faixas.
- Ruim, porque são 50 faixas (5 ms a 10 s; 68 no intervalo padrão de 1 ms a 30 s, contado no Micrometer 1.16.7). É o erro de cardinalidade mais comum: num levantamento da GitLab, 9 das 10 métricas mais caras eram histogramas.

### Opção 2: seis faixas fixas
- Bom, porque o custo é 7 séries por combinação, e as faixas viram um indicador de SLO.
- Ruim, porque a precisão é a das faixas.

### Opção 3: só a média
- Bom, porque não custa nada.
- Ruim, porque a média esconde os casos lentos, que são o que o percentil mostra, e o dashboard ficaria sem o p95 do plano.

### Fora da lista: histograma exponencial (*native histogram*)
Uma série só, com faixas automáticas. Ficou de fora porque o formato clássico de exportação do Prometheus não o suporta (especificação de compatibilidade do OpenTelemetry), e teríamos de provar que a imagem `otel-lgtm` o aceita: um risco para a apresentação. É o caminho a reavaliar numa stack de produção.

## Referências
- [Micrometer: Histograms and Percentiles](https://docs.micrometer.io/micrometer/reference/concepts/histogram-quantiles.html)
- [Micrometer: OTLP](https://docs.micrometer.io/micrometer/reference/implementations/otlp)
- [Prometheus: Histograms and summaries](https://prometheus.io/docs/practices/histograms/)
- [Prometheus: Native Histograms](https://prometheus.io/docs/specs/native_histograms/)
- [GitLab: cardinalidade dos histogramas (issue 476)](https://gitlab.com/gitlab-com/gl-infra/observability/team/-/issues/476)
- [OpenTelemetry: compatibilidade com Prometheus e OpenMetrics](https://opentelemetry.io/docs/reference/specification/compatibility/openmetrics/)
- [Grafana: métricas do Spring Boot](https://grafana.com/docs/grafana-cloud/knowledge-graph/enable-prom-metrics-collection/application-frameworks/springboot/)
