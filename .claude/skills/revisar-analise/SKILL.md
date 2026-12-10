---
name: revisar-analise
description: Revisa criticamente uma análise técnica em docs/analises/, procurando lacunas, riscos e inconsistências, fecha as decisões com o Gustavo e registra cada uma como ADR em docs/decisoes/. Use quando o Gustavo pedir para revisar uma análise.
argument-hint: <número ou nome da análise, ex.: 001>
disable-model-invocation: true
---

# Revisão da análise: $ARGUMENTS

Objetivo: olhar a análise como um revisor exigente olharia, **antes** de virar plano. Encontrar um problema aqui é barato; encontrá-lo em código é caro.

## Passos

1. **Leia** a análise indicada, o `CLAUDE.md`, os ADRs existentes em `docs/decisoes/` e o código citado. Se a análise não existir, pare e sugira `/analisar`.

2. **Revise com o checklist abaixo.** Para cada item, marque OK, Atenção ou Problema, sempre com uma explicação curta:
   - **Objetivo e escopo:** estão claros? O escopo cabe num ciclo?
   - **Regras de negócio:** são testáveis? Há casos de borda esquecidos (valores nulos, concorrência, horários, duplicidades)?
   - **Isolamento entre tenants:** existe algum caminho em que um tenant acessa dados de outro? O que acontece sem tenant, com um tenant inexistente ou com um tenant inativo?
   - **Segurança:** autenticação, autorização, validação de entrada, dados sensíveis em log, princípios da OWASP aplicáveis.
   - **Logs e observabilidade:** dá para rastrear uma requisição (tenant, usuário, correlation id)? Erros são diagnosticáveis?
   - **Decisões:** as opções foram comparadas de forma justa? Faltou alguma alternativa importante? A decisão contradiz algum ADR existente?
   - **Consistência:** requisitos, decisões e riscos batem entre si?
   - **Aprendizado:** os conceitos estão explicados de forma que o Gustavo consiga defender o assunto no PDI?

3. **Apresente os achados** ao Gustavo, do mais grave ao menos grave. Para cada problema, faça uma pergunta que ajude o Gustavo a pensar na solução antes de propor a sua.

4. **Discuta os achados e feche as decisões em aberto** com a skill `grilling`, em rodadas, até não restar nada assumido em silêncio. Aplique a skill `domain-modeling` quando aparecerem termos ambíguos. Ajuste a análise conforme o que for combinado.

5. **Registre os ADRs.** Para cada decisão que atenda aos critérios de [../domain-modeling/ADR-FORMAT.md](../domain-modeling/ADR-FORMAT.md) (difícil de reverter, surpreendente sem contexto e resultado de um trade-off real), crie `docs/decisoes/NNNN-<slug>.md` com o modelo [template-adr.md](template-adr.md) (formato MADR). As demais decisões ficam registradas só na análise. Numeração de quatro dígitos, sequencial e global. Se uma decisão substituir um ADR antigo, marque o antigo como "substituído por NNNN".

6. **Atualize a análise:** preencha a seção "Revisão" com o resumo dos achados e o que mudou, liste os ADRs relacionados e mude o status para `aprovada` (ou `revisada`, se ainda restarem pendências).

7. **Diga ao Gustavo** o que mudou, quais ADRs foram criados e que o próximo passo é `/planejar NNN`.
