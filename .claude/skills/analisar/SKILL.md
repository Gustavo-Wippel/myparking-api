---
name: analisar
description: Faz a análise técnica de uma feature ou épico do MyParking junto com o Gustavo, levantando objetivos, requisitos, opções e riscos, e gera docs/analises/NNN-<slug>.md. Use quando o Gustavo pedir para analisar, entender ou estudar uma feature antes de planejar.
argument-hint: <feature ou épico, ex.: multi-tenant>
disable-model-invocation: true
---

# Análise técnica: $ARGUMENTS

Objetivo: entender o problema **antes** de qualquer código, junto com o Gustavo. Esta fase não altera código.
A análise é um documento de aprendizagem: além de decidir, ela deve ensinar os conceitos envolvidos.

## Passos

1. **Contexto.** Leia o `CLAUDE.md`, o `GLOSSARY.md` (se existir), as análises em `docs/analises/`, os ADRs em `docs/decisoes/` e o código relacionado à feature. Anote o estado atual (o que já existe, o que falta).

2. **Objetivos com o Gustavo.** Antes de escrever, entreviste o Gustavo usando a skill `grilling` (rodadas de perguntas numeradas, cada uma com a sua recomendação). Cubra: o problema de negócio que a feature resolve, o que é obrigatório e o que fica para depois, e o que ele quer aprender com ela. Não presuma. Durante a entrevista, aplique a skill `domain-modeling`: desafie termos vagos, teste regras com cenários de borda e atualize o `GLOSSARY.md` assim que um termo for definido.

3. **Referências.** Pesquise na web como o mercado resolve o problema (documentação oficial do Spring, Hibernate e PostgreSQL, OWASP para segurança, artigos de referência). Prefira fontes oficiais. Guarde os links para a seção de referências.

4. **Escreva o rascunho** em `docs/analises/NNN-<slug>.md` usando o modelo [template-analise.md](template-analise.md). `NNN` é o próximo número livre com três dígitos. Regras:
   - Requisitos funcionais **e** não funcionais. Para os não funcionais, sempre considere: isolamento entre tenants, segurança, logs e observabilidade, e desempenho.
   - Regras de negócio escritas em linguagem de negócio, numeradas (RN-01, RN-02...), testáveis.
   - Para cada decisão em aberto: de 2 a 3 opções com prós e contras, a recomendação e o porquê. **Não decida pelo Gustavo.**
   - Uma seção "Conceitos" que explica, em português e com analogias quando ajudar, os termos técnicos que aparecem, com o termo de mercado em inglês.

5. **Decisões.** Leve as decisões em aberto ao Gustavo com a skill `grilling`: uma rodada só com as decisões que já podem ser tomadas, cada uma com a sua recomendação; as que dependem de outras ficam para as rodadas seguintes. Registre a escolha e a justificativa dele no documento. Decisões que ele quiser estudar melhor ficam como "em aberto".

6. **Feche** com status `rascunho` e diga ao Gustavo:
   - um resumo em poucas linhas do que a análise concluiu;
   - quais decisões ainda estão em aberto;
   - que o próximo passo é `/revisar-analise NNN`.
