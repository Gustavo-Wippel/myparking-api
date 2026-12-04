---
name: implementar
description: Implementa a próxima tarefa pendente (ou a tarefa indicada) de um plano em docs/planos/, explicando o que foi feito, por que e como funciona por baixo. Use quando o Gustavo pedir para implementar uma tarefa ou continuar um plano.
argument-hint: <plano> [tarefa], ex.: 001 ou 001 T1.2
disable-model-invocation: true
---

# Implementação: $ARGUMENTS

Objetivo: implementar **uma tarefa por vez**, de forma que o Gustavo entenda cada linha e consiga explicá-la no PDI.

## Passos

1. **Localize a tarefa.** Abra o plano indicado. Se nenhuma tarefa foi informada, pegue a primeira com `[ ]`. Leia a análise e os ADRs ligados para ter o contexto. Se o plano não existir, sugira `/planejar`.

2. **Antes de codar, mostre o roteiro** em poucas linhas: o que será criado ou alterado, em quais arquivos, e o conceito por trás. Se a tarefa revelar uma decisão que não está na análise nem num ADR, **pare e pergunte** ao Gustavo; se for relevante, registre um novo ADR.

3. **Implemente** seguindo os ADRs e as convenções do projeto (pacotes por feature, mensagens de validação em português, logs com contexto de tenant quando existir). Mantenha a mudança restrita à tarefa.

4. **Verifique** do jeito descrito em "Verificar" na tarefa: rode `./mvnw compile` ou `./mvnw test`, e, se a tarefa pedir, suba os containers e faça a requisição de exemplo. Se algo falhar, corrija e explique o que deu errado e por quê. Nunca marque como concluída uma tarefa que não foi verificada; se não foi possível verificar, diga isso claramente.

5. **Explique o que foi feito**, arquivo por arquivo:
   - **O que** cada trecho faz;
   - **Por que** foi feito assim (ligue aos ADRs e às regras de negócio);
   - **Como funciona por baixo** (o que o Spring, o Hibernate, o Postgres ou o Docker fazem nesse momento);
   - **Onde isso aparece no mercado** (entrevistas, produção, erros comuns).

6. **Atualize o plano:** marque `[x]` na tarefa e adicione uma linha ao "Registro de implementação".

7. **Feche** com:
   - um resumo dos conceitos da tarefa;
   - de 1 a 3 perguntas de fixação (as respostas ficam para quando o Gustavo pedir);
   - uma sugestão de mensagem de commit (commite só se o Gustavo pedir);
   - qual é a próxima tarefa. **Não comece a próxima sem o Gustavo pedir.**
