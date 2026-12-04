---
name: planejar
description: Transforma uma análise aprovada de docs/analises/ em um plano de ação com fases e tarefas pequenas e verificáveis, em docs/planos/NNN-<slug>.md. Use quando o Gustavo pedir para planejar uma feature já analisada.
argument-hint: <número ou nome da análise, ex.: 001>
disable-model-invocation: true
---

# Plano de ação: $ARGUMENTS

Objetivo: quebrar a análise aprovada em tarefas pequenas o bastante para serem implementadas, verificadas e entendidas uma de cada vez.

## Passos

1. **Leia** a análise indicada e os ADRs ligados a ela. Se o status da análise não for `aprovada`, avise o Gustavo e sugira `/revisar-analise` primeiro (ele pode escolher seguir mesmo assim).

2. **Monte o plano** em `docs/planos/NNN-<slug>.md` (mesmo número da análise) usando o modelo [template-plano.md](template-plano.md). Regras:
   - Organize em **fases** que entregam algo funcionando ao final (ex.: "roteamento com header" antes de "roteamento com JWT").
   - Cada **tarefa** deve caber em uma sessão de implementação curta e ter:
     - o que será feito e os arquivos envolvidos;
     - o conceito que ela ensina;
     - os critérios de aceite, ligados aos RF e RN da análise;
     - como verificar (comando, requisição HTTP de exemplo ou teste).
   - Ordene pelas dependências. Infraestrutura e configuração vêm antes do que depende delas.
   - Logs e tratamento de erros fazem parte de cada tarefa, não ficam para o fim.
   - Toda RN e todo RF da análise precisa aparecer em pelo menos uma tarefa. Inclua no fim do plano a tabela de rastreabilidade.

3. **Confira a consistência:** alguma tarefa contradiz um ADR? Algum requisito ficou sem tarefa? Corrija antes de mostrar.

4. **Apresente o plano** ao Gustavo em formato resumido (fases e títulos das tarefas). Pergunte se ele quer mudar a ordem, dividir ou cortar alguma tarefa. Ajuste conforme o que ele disser.

5. **Feche** dizendo que o próximo passo é `/implementar NNN`, que executa a próxima tarefa pendente.
