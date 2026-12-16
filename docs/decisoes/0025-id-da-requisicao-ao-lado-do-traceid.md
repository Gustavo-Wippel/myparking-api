# 0025: Manter o Id da requisição ao lado do traceId, também como atributo do span

- **Status:** aceito
- **Data:** 2026-12-16
- **Decidido por:** Gustavo
- **Análise de origem:** [006](../analises/006-observabilidade-com-grafana.md) (D6 e D13)
- **Complementa:** [0005](0005-respostas-de-erro-de-empresa.md) (o `requestId` em todo erro)

## Contexto e problema
A API já tem um **Id da requisição** (`requestId`). Ele vem do header `X-Request-ID` quando é recebido e válido; senão, é um UUID. Ele volta no header e em todo `ProblemDetail`, e o front o mostra como "Código:". Com o tracing (ADR 0024), toda requisição ganha também um `traceId` W3C, criado pelo `ServerHttpObservationFilter` do Spring Boot, que roda logo **depois** do nosso `RequestIdFilter`. Era preciso decidir se os dois convivem ou se um substitui o outro.

## Fatores de decisão
- A partir do id mostrado na tela de erro, achar os logs e a cascata no Grafana.
- Não mudar o contrato da API sem necessidade (header, corpo do erro, front e testes).
- Continuar aceitando o id vindo de um load balancer (D14 da análise 001).
- Um nome deve dizer o que o valor é.

## Opções consideradas
1. Trocar tudo pelo nome `traceId` (header `X-Trace-Id`, campo `traceId`)
2. Manter os dois, com o `requestId` também como atributo do span da requisição
3. Manter o nome `requestId`, mas com o valor do `traceId`

## Decisão
Escolhida: **opção 2**, porque o Grafana não tem impeditivo com os dois ids, o contrato não muda e o atributo no span faz o id da tela de erro abrir a cascata direto (no Tempo, `{ span.requestId = "…" }`).

- O `RequestIdFilter` continua o primeiro filtro (`HIGHEST_PRECEDENCE`), e o `MDC.clear()` continua no `finally` dele.
- A convenção de observação lê o `requestId` e o `tenant` quando a observação termina, o que acontece **antes** desse `clear()`.
- **A linha de access log fica sem `traceId`** (D13), porque é escrita depois que o trace fechou. Ela continua rastreável pelo `requestId` (RN-05).

### Consequências
- **Boas:** o header, o `ProblemDetail`, o front e os testes não mudam; o id do load balancer continua aceito; o id da tela leva aos logs (Loki) e à cascata (Tempo).
- **Ruins (e como lidamos com elas):**
  - **Cada linha de log tem dois ids.** O glossário define o **Id da requisição** e o diferencia do `traceId`.
  - **A linha de access log não tem o atalho do Grafana para a cascata.** Ela é achada pelo `requestId`.
  - **Pôr o `requestId` no span exige um passo próprio,** que lê o MDC no fim da observação. Ele depende da ordem dos filtros, e um teste garante essa ordem.

## Prós e contras das opções
### Trocar pelo nome `traceId`
- Bom, porque fica um id só, com o nome certo. O ASP.NET Core faz isso por padrão no `ProblemDetails`.
- Ruim, porque muda o contrato: 6 arquivos do front, 2 testes e2e, 7 testes de integração e o ADR 0005.
- Ruim, porque perde o `X-Request-ID` recebido: um texto livre não é um `traceId` válido, e a W3C manda ignorá-lo.

### Manter os dois, com o `requestId` no span (escolhida)
- Bom, porque não muda nada para quem usa a API e mantém a D14.
- Bom, porque ter um id de borda e um id de trace convivendo é comum (o `X-Request-ID` do Heroku e o `X-Amzn-Trace-Id` da AWS).
- Ruim, porque são dois ids para a mesma requisição.

### Mesmo nome, valor do `traceId`
- Bom, porque fica um id só e o front não muda.
- Ruim, porque o nome deixa de descrever o valor.
- Ruim, porque perde o `X-Request-ID` recebido e exige reordenar os filtros, o que quebraria a leitura do MDC no fim da observação.

## Referências
- [W3C Trace Context](https://www.w3.org/TR/trace-context-1/)
- [Spring Boot 4.0: Tracing](https://docs.spring.io/spring-boot/4.0/reference/actuator/tracing.html)
- [ASP.NET Core: `traceId` no ProblemDetails](https://source.dot.net/Microsoft.AspNetCore.Mvc.Core/Infrastructure/DefaultProblemDetailsFactory.cs.html)
