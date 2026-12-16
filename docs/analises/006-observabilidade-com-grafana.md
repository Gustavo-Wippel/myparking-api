# Análise 006: Observabilidade com Grafana (logs, traces e métricas)

- **Status:** aprovada
- **Data:** 2026-12-16
- **ADRs relacionados:** [0024](../decisoes/0024-observabilidade-com-opentelemetry-e-grafana.md), [0025](../decisoes/0025-id-da-requisicao-ao-lado-do-traceid.md), [0026](../decisoes/0026-instrumentacao-jdbc-por-pool.md), [0027](../decisoes/0027-latencia-http-em-faixas-fixas.md)

## 1. Objetivo
Hoje, para investigar um erro, a equipe da plataforma procura o `requestId` no console da API. Não há como ver o tempo gasto em cada etapa nem a saúde de cada **Empresa**. Esta feature cria um "mini Dynatrace": a API envia logs, traces e métricas por OpenTelemetry para um Grafana no `docker-compose`. Ali, a partir do **Id da requisição** mostrado numa tela de erro, o **Admin da plataforma** encontra os logs e a cascata (waterfall) da requisição, e um dashboard mostra requisições, erros, latência e pools por **Empresa**. A feature também serve à apresentação do PDI.

## 2. O que o Gustavo quer aprender
- Os três sinais do OpenTelemetry (logs, traces e métricas) e o protocolo OTLP.
- Tracing distribuído: trace, span e a propagação pelo padrão W3C (`traceparent`).
- Propagação de contexto entre threads (marcado para estudar, ver seção 12).
- Amostragem (sampling) de traces.
- Cardinalidade de métricas e de rótulos de log.

## 3. Estado atual
**Já existe** (ciclos 001 e 003):
- Logs pelo SLF4J e Logback, só no console. Fora do `dev`, cada linha sai em JSON ECS (`logging.structured.format.console: ecs`). No `dev` e nos testes, sai em texto com `[requestId] [tenant] [user]`.
- O MDC recebe `requestId` (do `RequestIdFilter`, com ordem `HIGHEST_PRECEDENCE`), `tenant` (do `TenantFilter`, só depois de validar o formato) e `user` (do `AuthenticatedUserMdcFilter`, depois da autenticação).
- O `requestId` volta no header `X-Request-ID` e no campo `requestId` de todo `ProblemDetail` (ADR 0005). O front mostra esse valor como "Código:" nas telas de erro (RF-08 da análise 004).
- O logger `audit` registra as mudanças de status das **Empresas**, e os key-values do SLF4J 2 (`atInfo().addKeyValue`) entram como campos no JSON.
- Duas trocas de thread copiam o MDC à mão: o e-mail de redefinição de senha (`PasswordService.sendInBackground`, no `applicationTaskExecutor`) e a criação do pool de uma **Empresa** (`TenantRoutingDataSource`, numa virtual thread, pelo `withContext`).
- O pool de cada **Empresa** tem nome próprio (`tenant-<slug>`) desde o ciclo 001, pensado para métricas.

**Falta:**
- Não há tracing, actuator, Micrometer nem exportação de nenhum sinal.
- Os pools das **Empresas** são criados à mão (`new HikariDataSource`) e não são beans do Spring. Por isso o Spring Boot **não** gera as métricas deles sozinho: o `TenantDataSourceFactory` precisará ligar o `MetricsTrackerFactory` do Hikari ao Micrometer. Quando um pool sai do cache, as métricas dele precisam sair também.
- O `docker-compose` tem três serviços (os dois Postgres e o Mailpit) e nenhum de observabilidade.

## 4. Escopo
- **Dentro:**
  - O `grafana/otel-lgtm` no `docker-compose` do `dev`, com volume e login vindo do `.env`.
  - A API envia logs, traces e métricas por OTLP. O console continua como está.
  - As consultas SQL aparecem na cascata.
  - O trabalho feito em outra thread aparece na cascata.
  - Um dashboard salvo no repositório e carregado automaticamente.
  - A ligação entre o **Id da requisição** da tela de erro e a cascata (D6).
- **Fora (fica para depois):**
  - Métricas de negócio, como check-ins por hora.
  - Uma stack de observabilidade de produção. Fora do `dev`, só o endereço OTLP fica configurável.
  - Uma tela de logs dentro do MyParking (opção C da conversa inicial).
  - Alertas.
  - Logs do front.

## 5. Requisitos
### Funcionais
- **RF-01:** A API envia logs, traces e métricas por OTLP para um endereço configurável por variável de ambiente.
- **RF-02:** O `docker-compose` sobe o Grafana com Loki (logs), Tempo (traces) e Prometheus (métricas) já ligados entre si.
- **RF-03:** A partir do **Id da requisição** mostrado num erro, a equipe da plataforma acha no Grafana todas as linhas de log da requisição, inclusive a de access log, e a cascata dela.
- **RF-04:** A cascata mostra cada consulta SQL da requisição, o pool em que ela rodou (o da **Empresa**, `tenant-<slug>`, ou o do autenticador) e o tempo dela.
- **RF-05:** A cascata inclui o trabalho que roda em outra thread: o envio do e-mail e a criação do pool de uma **Empresa**.
- **RF-06:** Um dashboard mostra as requisições, os erros e a latência por **Empresa**, os pools do HikariCP por **Empresa** e a JVM.
- **RF-07:** Toda linha de log enviada traz o `traceId`, o `spanId`, a **Empresa**, o **Usuário** e o id da requisição (conforme D6).

### Regras de negócio
- **RN-01:** Só a equipe da plataforma acessa o Grafana. Nenhum **Usuário** de uma **Empresa** vê esses dados, porque o Grafana junta todas as **Empresas** num lugar só.
- **RN-02:** Nenhum sinal carrega e-mail, senha, token, cookie, placa, os valores dos parâmetros de uma consulta SQL ou os valores que o Postgres põe no detalhe de um erro (ex.: `Key (email)=(…) already exists`). O **Usuário** aparece só pelo id.
- **RN-03:** Toda requisição de uma **Empresa** é identificável pela **Empresa** nos três sinais.
- **RN-04:** Uma falha da observabilidade (Grafana fora do ar, fila cheia) nunca derruba nem atrasa uma requisição.
- **RN-05:** Toda requisição é rastreável pelo **Id da requisição**: no Loki ele acha todas as linhas de log dela (inclusive a de access log, que não tem `traceId`), e no Tempo ele acha a cascata (atributo `requestId` do span da requisição).

### Não funcionais
- **Isolamento entre tenants:** Os dados de todas as **Empresas** ficam juntos no Grafana, por isso vale a RN-01. O rótulo `tenant` das métricas vem só da **Empresa** do JWT assinado (plano 003), nunca de uma entrada livre. Assim, ninguém de fora consegue inventar valores e criar séries sem fim (ver cardinalidade na seção 6).
- **Segurança:**
  - O login do Grafana vem do `.env`, com `${VAR:?}`, e o acesso anônimo fica desligado.
  - As portas do Grafana e do OTLP ficam presas ao `127.0.0.1`.
  - Os spans de SQL levam o texto da consulta com `?`, nunca os valores (RN-02).
  - As três URLs JDBC (autenticador, provisionador e **Empresas**) ganham `logServerErrorDetail=false`. O driver do Postgres deixa de pôr o detalhe do erro, que traz os valores, nas exceções. Com isso, o dado não chega ao console, ao Loki nem ao Tempo (RN-02, D12).
  - Se as métricas exigirem o actuator, só o `health` fica exposto na web.
- **Logs e observabilidade:**
  - O console não muda: JSON ECS fora do `dev` e texto no `dev`.
  - O envio OTLP é uma cópia a mais, não substitui o console.
  - Nos testes, o envio fica desligado.
- **Desempenho:**
  - O envio é assíncrono e em lotes (batch). Se a fila encher, os sinais são descartados (RN-04).
  - A amostragem é de 100% no `dev` e configurável fora dele (o padrão do Spring Boot é 10%).
  - O custo de cada span de SQL deve ser medido no plano.

## 6. Conceitos

**Observabilidade e APM.** Observabilidade é conseguir responder "o que está acontecendo lá dentro?" só olhando o que o sistema emite. Ela se apoia em três sinais (os "três pilares"):
- **logs:** o que aconteceu, linha a linha;
- **métricas:** números agregados no tempo, como requisições por segundo ou a latência p95 (o tempo dentro do qual ficam 95% das requisições);
- **traces:** o caminho de uma requisição, etapa por etapa.

APM (*Application Performance Monitoring*) é o produto que junta os três, como o Dynatrace, o Datadog ou o New Relic. O "mini Dynatrace" deste ciclo é a versão aberta disso.

**OpenTelemetry (OTel) e OTLP.** O OpenTelemetry é o padrão aberto, da CNCF, para gerar e enviar os três sinais. O OTLP é o protocolo de envio dele, pela porta 4317 (gRPC) ou 4318 (HTTP). A vantagem: a API envia OTLP e não sabe quem recebe. Trocar o Grafana pelo Dynatrace ou pelo Datadog muda só o endereço. O **Collector** é um intermediário que recebe OTLP e repassa a cada banco: os logs ao Loki, os traces ao Tempo, as métricas ao Prometheus.

**LGTM.** É a sigla da pilha da Grafana: **L**oki (logs), **G**rafana (as telas), **T**empo (traces) e **M**imir ou Prometheus (métricas). A imagem `grafana/otel-lgtm` põe tudo num container, junto com o Collector, para dev e demonstração.

**Micrometer Observation.** É a API que o Spring usa por dentro. Uma "observação" de uma requisição HTTP gera **ao mesmo tempo** a métrica `http.server.requests` e um span. O Spring Boot liga o Micrometer ao OpenTelemetry (a "ponte", *bridge*). Por isso quase nada precisa ser escrito à mão.

**Trace e span (a cascata).** Um **trace** é uma requisição inteira, e um **span** é uma etapa dela, com início, fim e atributos. Os spans formam uma árvore: o span da requisição HTTP é o pai, e cada consulta SQL é um filho. No Grafana, essa árvore aparece como uma cascata de barras (waterfall). É como o extrato de uma entrega: "saiu do centro às 10:00, passou pela triagem das 10:05 às 10:20, saiu para entrega às 10:30".

**`traceId`, `spanId` e o W3C Trace Context.** O `traceId` tem 32 caracteres hexadecimais minúsculos e identifica o trace inteiro. O `spanId` tem 16 e identifica uma etapa. Entre serviços, o contexto viaja no header `traceparent`, no formato `00-<traceId>-<spanId>-01`. Um valor fora do formato é ignorado, segundo a regra da W3C. O Spring Boot põe `traceId` e `spanId` no MDC sozinho. É assim que cada linha de log aponta para a sua cascata.

**Amostragem (sampling).** Guardar o trace de toda requisição custa caro, então se guarda uma fração. O padrão do Spring Boot é 10%. Toda requisição continua tendo `traceId` nos logs, mas só as amostradas têm cascata no Tempo. No `dev`, a fração é 100%. A decisão é tomada no começo do trace (*head sampling*) e passa adiante pelo `traceparent`, para um serviço não guardar metade de um trace.

**Cardinalidade.** É o número de valores diferentes que um rótulo pode ter.
- **Nas métricas,** cada combinação de rótulos é uma série separada no Prometheus. `tenant` com 50 **Empresas** gera 50 séries por métrica, o que é aceitável. `user` com 100 mil **Usuários** gera 100 mil séries e derruba o Prometheus. Por isso o id do **Usuário** nunca vira rótulo de métrica.
- **No Loki,** a regra é parecida. Poucos rótulos de índice (*index labels*), como o nome do serviço, decidem onde o log é guardado. O resto, como `traceId`, `requestId`, `tenant` e `user`, vai como *structured metadata*: dados que o Loki filtra sem criar índice.

É um erro comum em produção e aparece com frequência em entrevistas.

**Método RED.** É a receita de mercado para o painel de um serviço que atende requisições. Para cada serviço (aqui, para cada **Empresa**), ele mostra três números:
- **R**ate: requisições por segundo;
- **E**rrors: quantas delas falharam;
- **D**uration: quanto tempo levaram, em percentis como p50, p95 e p99.

O dashboard da D5 segue esse método. Existe um "irmão" para recursos, o método **USE** (*Utilization, Saturation, Errors*), que cabe aos pools do HikariCP: conexões em uso, requisições esperando conexão e timeouts.

**Instrumentação por proxy.** Para medir cada consulta sem mexer no Hibernate, a biblioteca põe um **proxy** (um intermediário com a mesma interface) na frente do `DataSource`. Cada chamada passa por ele, que abre um span, repassa a chamada ao `DataSource` de verdade e fecha o span. O cuidado é **onde** pôr o proxy. Na frente do roteador, ele não sabe de qual **Empresa** é a conexão. E quem espera a classe concreta (`TenantRoutingDataSource`) recebe o proxy e quebra. Por isso a D4 põe o proxy em cada pool.

**Propagação de contexto entre threads (context propagation).** O conceito por trás da D9, explicado em detalhe porque foi marcado para estudo.

1. **O problema.** O "trace atual" vive num `ThreadLocal`, como o MDC: cada thread enxerga o seu. Quando a requisição passa um trabalho para outra thread (o e-mail no `applicationTaskExecutor`, a criação do pool numa virtual thread), a thread nova começa sem trace.
2. **O que fazemos hoje.** Copiamos o MDC à mão, o mapa de textos `requestId`, `tenant` e `user`. Isso basta para os **logs**, porque a linha da outra thread sai com o mesmo `requestId`.
3. **Por que não basta com tracing.** Copiar o texto do `traceId` não leva o **span** junto. Na thread nova não existe "span atual", então o que ela faz fica sem pai. O envio do e-mail e as consultas da criação do pool viram um trace órfão, com outro `traceId`, ou nem aparecem. A cascata da requisição termina antes da hora.
4. **A analogia.** É uma corrida de revezamento. Copiar o MDC é escrever o número da equipe num papel e entregar o papel: o corredor seguinte consegue dizer "sou da equipe 4bf9" (o log), mas o cronômetro da prova só conta quem está com o **bastão** (o span). A propagação de contexto entrega o bastão de verdade e o pega de volta no fim.
5. **Como o Spring resolve.** O `ContextPropagatingTaskDecorator`, do Spring Framework, embrulha cada tarefa enviada a um executor. Antes de enfileirar, ele tira uma "foto" (`ContextSnapshot`) de todos os `ThreadLocal` registrados na biblioteca *context-propagation* do Micrometer. Na thread nova, ele restaura a foto antes de rodar a tarefa e limpa tudo depois. O span atual faz parte da foto, então o que a tarefa faz vira filho do span da requisição. O Spring Boot aplica sozinho um `TaskDecorator` declarado como bean ao `applicationTaskExecutor`. Para o executor próprio do `TenantRoutingDataSource`, a mesma biblioteca oferece um embrulho do `ExecutorService`.
6. **O ponto a conferir no plano.** As nossas chaves de MDC (`requestId`, `tenant`, `user`) não entram na foto sozinhas. Elas precisam de um acessor registrado (a biblioteca tem um para o MDC do SLF4J). Sem isso, continuaria sendo preciso copiá-las à mão.
7. **Onde isso aparece no mercado.** Em `@Async`, `CompletableFuture`, filas e programação reativa. A pergunta clássica de entrevista é: "o `traceId` some quando eu uso `@Async`. Por quê, e como resolve?"

**Appender OTLP do Logback.** Um appender é o "destino" de uma linha de log no Logback: o console é um, um arquivo é outro. O appender do OpenTelemetry envia cada linha como um registro OTLP, já com o `traceId` e o `spanId` do span atual. O Spring Boot **não** o instala sozinho. Ele entra no `logback-spring.xml` e é ligado ao bean `OpenTelemetry` na inicialização. A opção `captureMdcAttributes` diz quais chaves do MDC viram atributos do registro.

## 7. Decisões

### D1: Qual stack de observabilidade?
| Opção | Prós | Contras |
|---|---|---|
| A) `grafana/otel-lgtm` + OpenTelemetry na API | Logs, traces e métricas ligados; padrão de mercado; o front não muda | O login do Grafana é separado do nosso JWT; a imagem é só para dev e demonstração; o starter do OTel puxa dependências alpha |
| B) Tela própria, com os logs numa tabela | A autorização é a nossa | Reinventa a roda; um `INSERT` por linha de log; o `DBAppender` saiu do Logback; só logs, sem traces |
| C) Híbrido: tela própria que consulta o Loki | A autorização é a nossa, e o armazenamento é de mercado | Mais peças; risco de LogQL injection; exige toda a infraestrutura da A |

- **Recomendação:** A, porque entrega o que faz um APM ser um APM com pouco código.
- **Escolha do Gustavo:** A.
- **Justificativa:** "segue o padrão mesmo"; o Grafana "vai agregar muito no projeto".
- **ADR:** [0024](../decisoes/0024-observabilidade-com-opentelemetry-e-grafana.md).

### D2: Quem acessa e como?
| Opção | Prós | Contras |
|---|---|---|
| A) Só a equipe da plataforma, com login do `.env`, sem acesso anônimo, nas portas do `127.0.0.1` | Segue o padrão do compose; cumpre a RN-01 | Mais uma senha no `.env` |
| B) Login padrão `admin/admin` | Nada para configurar | Senha conhecida; vai contra o padrão do projeto |

- **Recomendação:** A.
- **Escolha do Gustavo:** A (Q1 e Q11 da entrevista).

### D3: Quais sinais?
| Opção | Prós | Contras |
|---|---|---|
| A) Logs, traces e as métricas automáticas (HTTP, JVM, HikariCP) | Mostra o multi-tenant sem código de métrica próprio | Os pools manuais exigem ligar o Hikari ao Micrometer |
| B) A, mais métricas de negócio | Dashboard mais rico | Código próprio e decisões de cardinalidade a mais |
| C) Só logs e traces | Menos peças | Sem dashboard de saúde |

- **Recomendação:** A, deixando as métricas de negócio para depois.
- **Escolha do Gustavo:** A (Q2).

### D4: As consultas SQL entram na cascata, e onde fica a instrumentação?
Na análise, a pergunta era só "entram?" (Q3: sim, com o `datasource-micrometer`). A revisão (achado 2) mostrou que o **onde** também importa.

| Opção | Prós | Contras |
|---|---|---|
| A) Proxy automático do starter em cada bean `DataSource` | Zero código | Troca o `TenantRoutingDataSource`, injetado pela classe concreta, e a API não sobe (o mesmo bug do [PR #13054 do OpenTelemetry](https://redirect.github.com/open-telemetry/opentelemetry-java-instrumentation/pull/13054)); o span diria "tenantDataSource", não a **Empresa** |
| B) Proxy manual em cada pool: no `TenantDataSourceFactory` e nos beans do autenticador e do provisionador, com o automático desligado | O span sai com o nome do pool (`tenant-acme`); o roteador fica intocado | Configuração própria; testar que o proxy não quebra o `unwrap(PGConnection.class)` do provisionador |
| C) Sem SQL na cascata | Nada de novo | A cascata tem um nível só |

- **Recomendação:** B.
- **Escolha do Gustavo:** B (Q3 da análise e Q2 da revisão). A compatibilidade da versão da biblioteca (a 2.3.1 depende do Boot 4.1, e estamos no 4.0.8) é conferida no plano.
- **ADR:** [0026](../decisoes/0026-instrumentacao-jdbc-por-pool.md).

### D5: Dashboard pronto?
| Opção | Prós | Contras |
|---|---|---|
| A) Um dashboard em JSON no repositório, carregado na subida do container | Pronto para a apresentação; versionado | Um arquivo JSON grande para manter |
| B) Montar as telas à mão no Grafana | Nada para versionar | Some com o volume; não se repete |

- **Recomendação:** A, um só.
- **Escolha do Gustavo:** A (Q4).
- **Na T4.1:** a latência p50/p95/p99 pede faixas de tempo na métrica HTTP. O Gustavo escolheu seis faixas fixas (50 ms a 2,5 s) em vez das automáticas, pela regra de cardinalidade: [ADR 0027](../decisoes/0027-latencia-http-em-faixas-fixas.md).

### D6: Como o id da requisição convive com o `traceId`?
Hoje o id é o `requestId` (UUID ou o `X-Request-ID` recebido). O `traceId` nasce no `ServerHttpObservationFilter` do Spring Boot, com ordem `HIGHEST_PRECEDENCE + 1` (conferido no jar 4.0.8), logo **depois** do nosso `RequestIdFilter`.

| Opção | Header / corpo do erro | Prós | Contras |
|---|---|---|---|
| A) Trocar pelo nome `traceId` | `X-Trace-Id` / `"traceId"` | Um id só, com o nome certo; o ASP.NET Core faz assim por padrão | Muda o contrato: 6 arquivos do front, 2 e2e, 7 ITs e o ADR 0005; perde o `X-Request-ID` recebido (D14 da análise 001) |
| B) Manter os dois, com o `requestId` também como atributo do span | `X-Request-ID` / `"requestId"` (como hoje) | Contrato intacto; mantém a D14; no Tempo, a busca `{ span.requestId = "…" }` acha a cascata direto | Dois ids por linha de log; precisa de um passo para pôr o `requestId` no span |
| C) Mesmo valor, nome antigo: `requestId` = `traceId` | `X-Request-ID` / `"requestId"` com o valor do `traceId` | Um id só; o front não muda | O nome não descreve o valor; perde o `X-Request-ID` recebido; exige reordenar os filtros |

- **No Grafana, nenhuma das três tem impeditivo:** o Loki filtra por qualquer campo, e cada linha de log já traz o `traceId` para abrir a cascata.
- **Recomendação:** B. O contrato e a D14 ficam intactos, e, com o `requestId` no span, o **Id da requisição** da tela abre a cascata direto. Ter um id de borda e um id de trace convivendo é comum (o `X-Request-ID` do Heroku e o `X-Amzn-Trace-Id` da AWS, por exemplo). Na rodada anterior a recomendação era C. Mudou ao descobrirmos que o atributo no span elimina o passo a mais da B.
- **Escolha do Gustavo:** B. Os dois ids continuam, e o `requestId` entra também como atributo do span.
- **Justificativa:** o Grafana não tem impeditivo com os dois ids, o contrato da API e o front não mudam, e o atributo no span faz o **Id da requisição** da tela de erro abrir a cascata direto.
- **ADR:** [0025](../decisoes/0025-id-da-requisicao-ao-lado-do-traceid.md).

### D7: A **Empresa** e o **Usuário** nos sinais
| Opção | Prós | Contras |
|---|---|---|
| A) `tenant` nos spans e como rótulo da métrica HTTP; `user` só nos logs e spans | Dashboard por **Empresa**; cardinalidade controlada | Uma convenção de observação a escrever |
| B) `tenant` só nos logs | Nada de novo | Sem dashboard por **Empresa** |
| C) `tenant` e `user` como rótulos de métrica | Mais filtros | Explosão de cardinalidade |

- **Recomendação:** A.
- **Escolha do Gustavo:** A (Q8).
- **ADR:** a regra de cardinalidade entra no [0024](../decisoes/0024-observabilidade-com-opentelemetry-e-grafana.md), porque é uma restrição que não aparece no código.

### D8: Como os logs chegam ao Loki?
| Opção | Prós | Contras |
|---|---|---|
| A) Direto por OTLP, pelo appender do OpenTelemetry no Logback, com o console intacto | Funciona com a API rodando fora do Docker (`mvnw`); cada log já leva o `traceId` | Um `logback-spring.xml` e a instalação do appender na inicialização |
| B) A API só no stdout, e um coletor (Alloy) lendo os logs do container | A API não sabe do Loki | Exige pôr a API num container; o Promtail chegou ao fim da vida em 2026-03-02 |

- **Recomendação:** A.
- **Escolha do Gustavo:** A (Q9).

### D9: O trabalho em outra thread entra na cascata?
| Opção | Prós | Contras |
|---|---|---|
| A) Sim: trocar a cópia manual do MDC pela propagação de contexto (`ContextPropagatingTaskDecorator` e o embrulho do executor) | A criação do pool de uma **Empresa** aparece na cascata; ensina propagação | As nossas chaves de MDC precisam de um acessor registrado (seção 6) |
| B) Não: manter a cópia manual | Nada muda | O e-mail e a criação do pool viram traces órfãos |

- **Recomendação:** A.
- **Escolha do Gustavo:** A (Q10), marcada para estudar (seção 12).

### D10: Os dados do Grafana sobrevivem a um restart?
| Opção | Prós | Contras |
|---|---|---|
| A) Com volume | O histórico fica para a apresentação | O disco cresce; para zerar, `docker compose down -v` |
| B) Sem volume, como o Mailpit | Sempre limpo | O histórico some a cada restart |

- **Recomendação:** A.
- **Escolha do Gustavo:** A (Q12).

### D11: Em quais ambientes?
- **Escolha do Gustavo:** o Grafana só no `docker-compose` do `dev`. Fora do `dev`, só o endereço OTLP por variável de ambiente (Q7).
- **Opção descartada:** uma stack de produção, fora do escopo do PDI.

### D12: Como evitar que os valores dos erros do Postgres cheguem aos sinais? (revisão, achado 1)
| Opção | Prós | Contras |
|---|---|---|
| A) `logServerErrorDetail=false` nas três URLs JDBC | Corta na origem: o console, o Loki e o Tempo ficam protegidos de uma vez; é uma opção do próprio driver | Quem depura perde o "qual valor duplicou" (a constraint violada continua na mensagem) |
| B) Filtrar a mensagem no envio ao Grafana | O console mantém o detalhe | O dado continua no console; exige código próprio, que pode esquecer um caminho |
| C) Aceitar | Nada muda | Fere a RN-02, e o dado fica guardado e pesquisável |

- **Recomendação:** A.
- **Escolha do Gustavo:** A (Q1 da revisão). A RN-02 vira um teste: provocar uma duplicidade e conferir que o e-mail não aparece na exceção.
- Sem ADR: é uma linha de configuração, fácil de reverter.

### D13: A linha de access log precisa do `traceId`? (revisão, achado 3)
O access log é escrito no `finally` do `RequestIdFilter`, que roda antes do filtro de observação e, por isso, termina depois que o trace fechou.

| Opção | Prós | Contras |
|---|---|---|
| A) Aceitar a linha sem `traceId`; ela tem o `requestId`, e o span também | Nada muda na ordem dos filtros | Nessa linha, o Grafana não oferece o atalho para a cascata |
| B) Pôr o `RequestIdFilter` depois do filtro de observação | A linha ganha o `traceId` | O `MDC.clear()` passaria a rodar antes de a observação terminar, e a convenção não leria mais `tenant` nem `requestId` |

- **Recomendação:** A.
- **Escolha do Gustavo:** A (Q3 da revisão), "desde que seja possível rastrear pelo `requestId`". A condição virou a RN-05.
- Sem ADR: é consequência da D6, registrada no 0025.

## 8. Riscos
| Risco | Impacto | Mitigação |
|---|---|---|
| O `datasource-micrometer` 2.3.1 pede o Boot 4.1, e estamos no 4.0.8 | Não compila, ou falha em execução | No plano, achar a versão compatível ou avaliar subir o Boot |
| O proxy automático do starter troca o `TenantRoutingDataSource` | A API não sobe | D4 B: automático desligado e proxy manual em cada pool; teste de subida |
| O proxy do provisionador quebra o `unwrap(PGConnection.class)` | O provisionamento falha ao definir a senha | Teste do provisionamento com o proxy ligado |
| O buffer do appender perde os logs da subida (migrations de cada **Empresa**, pools) | Faltam linhas no Loki | Conferir o tamanho do buffer no código oficial (parece ser 1000) e medir a subida com as **Empresas** de demonstração |
| O starter do OpenTelemetry puxa dependências alpha | Mudanças entre versões | Fixar as versões; ler as notas da versão |
| Os spans de SQL vazam os valores dos parâmetros (uma placa, por exemplo) | Fere a RN-02 | Conferir que os valores ficam desligados; teste que confere o atributo |
| Os pools das **Empresas** não aparecem nas métricas, ou as métricas de um pool despejado ficam para trás | Dashboard errado | Ligar o `MetricsTrackerFactory` no `TenantDataSourceFactory`; conferir que fechar o pool remove as métricas |
| A linha de access log é escrita depois que o trace fechou | Ela sai sem `traceId` | Aceito (D13): ela tem o `requestId`, que também está no span (RN-05) |
| O Grafana fora do ar enche o console de avisos do exportador | Ruído | Configurar o nível de log do exportador |
| O container LGTM pesa no Docker Desktop | Máquina lenta na apresentação | Medir no plano; desligar o que não for usado |

## 9. Perguntas em aberto
- Nenhuma decisão em aberto.

## 10. Referências
- [OpenTelemetry com o Spring Boot (blog do Spring)](https://spring.io/blog/2025/11/18/opentelemetry-with-spring-boot/)
- [Spring Boot: Observability](https://docs.spring.io/spring-boot/4.1/reference/actuator/observability.html)
- [Spring Boot 4.0: Tracing (amostragem e MDC)](https://docs.spring.io/spring-boot/4.0/reference/actuator/tracing.html)
- [Spring Boot: Loggers (instalação do appender do OpenTelemetry)](https://docs.spring.io/spring-boot/4.1/reference/actuator/loggers.html)
- [Spring Framework: Observability Support](https://docs.spring.io/spring-framework/reference/integration/observability.html)
- [Micrometer Context Propagation](https://spring.io/projects/micrometer-context-propagation)
- [W3C Trace Context](https://www.w3.org/TR/trace-context-1/)
- [Grafana: docker-otel-lgtm](https://grafana.com/docs/opentelemetry/docker-lgtm/)
- [Loki: envio por OpenTelemetry (labels e structured metadata)](https://grafana.com/docs/loki/latest/send-data/otel/)
- [Loki HTTP API](https://grafana.com/docs/loki/latest/reference/loki-http-api/)
- [Promtail: fim da vida](https://grafana.com/docs/loki/latest/send-data/promtail/)
- [datasource-micrometer](https://jdbc-observations.github.io/datasource-micrometer/docs/current/docs/html/)
- [datasource-micrometer-spring-boot 2.3.1 (Maven Central)](https://central.sonatype.com/artifact/net.ttddyy.observation/datasource-micrometer-spring-boot/2.3.1)
- [OpenTelemetry: instrumentação do Spring Boot starter (logback-appender)](https://opentelemetry.io/docs/zero-code/java/spring-boot-starter/out-of-the-box-instrumentation/)
- [ASP.NET Core: `traceId` no ProblemDetails](https://source.dot.net/Microsoft.AspNetCore.Mvc.Core/Infrastructure/DefaultProblemDetailsFactory.cs.html)
- [Dynatrace: logs ligados aos traces](https://www.dynatrace.com/news/blog/automatic-connection-of-logs-and-traces-accelerates-ai-driven-cloud-analytics/)
- [pgjdbc: `logServerErrorDetail` (PR #1579)](https://github-redirect.dependabot.com/pgjdbc/pgjdbc/pull/1579)
- [pgjdbc: propriedades de conexão (README)](https://sources.debian.org/src/libpgjava/42.7.8-2/README.md)
- [OpenTelemetry: proxy de `DataSource` envolvendo um `AbstractRoutingDataSource` (PR #13054)](https://redirect.github.com/open-telemetry/opentelemetry-java-instrumentation/pull/13054)

## 11. Revisão
**Data:** 2026-12-16. **Resultado:** aprovada, sem pendências.

| # | Achado | Gravidade | O que mudou |
|---|---|---|---|
| 1 | O detalhe dos erros do Postgres (`Key (email)=(…)`) iria para o Loki e para os spans, furando a RN-02. Já acontecia no console | Problema | D12: `logServerErrorDetail=false` nas três URLs JDBC; RN-02 ampliada e testável |
| 2 | O proxy automático do `datasource-micrometer` trocaria o `TenantRoutingDataSource` (injetado pela classe concreta) e não mostraria a **Empresa** no span | Problema | D4 revista: proxy manual em cada pool; RF-04 reescrita; ADR 0026 |
| 3 | O risco do access log apontava para a D6, mas a escolha B não reordena os filtros | Atenção | D13: aceitar a linha sem `traceId`; RN-05 garante o rastreio pelo **Id da requisição** |
| 4 | Os logs da subida podem passar do buffer do appender | Atenção | Novo risco, com verificação no plano |
| 5 | "Código" tinha dois sentidos: o `code` do erro e o `requestId` que o front rotula "Código:" | Atenção | Termo **Id da requisição** no `GLOSSARY.md`; RF-03 e objetivo reescritos |
| 6 | Faltavam o método RED nos Conceitos e a regra do actuator | Atenção | Conceitos de RED/USE e de instrumentação por proxy; requisito de segurança do actuator |

**OK sem mudança:**
- **Isolamento:** o `tenant` vem do JWT assinado, e a RN-01 restringe o Grafana à equipe da plataforma.
- **ADRs existentes:** a D6 mantém o ADR 0005 (`requestId` no erro), e as métricas dos pools complementam o 0022 (despejo).

**ADRs criados:** [0024](../decisoes/0024-observabilidade-com-opentelemetry-e-grafana.md), [0025](../decisoes/0025-id-da-requisicao-ao-lado-do-traceid.md), [0026](../decisoes/0026-instrumentacao-jdbc-por-pool.md).

## 12. Para estudar (levar ao plano 006)
Tópicos que o Gustavo marcou para estudar antes de apresentar. O `/planejar 006` copia esta lista para a seção "Para estudar (apresentação do PDI)" do plano.

- **Propagação de contexto entre threads** (D9, Q10 da entrevista). A explicação completa está na seção 6. Pontos para dominar:
  - por que copiar o MDC leva o id para os logs, mas não leva o span para a cascata;
  - o que o `ContextPropagatingTaskDecorator` faz com cada tarefa (a foto antes, a restauração e a limpeza depois);
  - por que as nossas chaves de MDC precisam de um acessor registrado;
  - a pergunta de entrevista: "o `traceId` some no `@Async`. Por quê, e como resolve?"
