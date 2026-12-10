# ADR Format (adaptado para o MyParking)

ADRs ficam em `docs/decisoes/` com numeração sequencial de quatro dígitos: `0001-slug.md`, `0002-slug.md`...
Crie a pasta só quando o primeiro ADR for necessário. Para numerar, procure o maior número existente em `docs/decisoes/` e some um.

## Modelo

Use o modelo MADR em [../revisar-analise/template-adr.md](../revisar-analise/template-adr.md), escrito em português.
Como este é um projeto de aprendizagem (PDI), **sempre** preencha "Opções consideradas" e "Prós e contras": o raciocínio por trás da escolha é o que o Gustavo precisa saber defender.

## Quando uma decisão muda

Não apague o ADR antigo. Crie um novo ADR com a nova decisão, cite o antigo nas opções consideradas ("fizemos isso e abandonamos porque...") e mude o status do antigo para `substituído por NNNN`. O histórico de decisões faz parte do material do PDI.

## Quando oferecer um ADR

As três condições precisam ser verdadeiras:

1. **Difícil de reverter:** mudar de ideia depois tem um custo relevante.
2. **Surpreendente sem contexto:** quem ler o código no futuro vai se perguntar "por que fizeram assim?".
3. **Resultado de um trade-off real:** havia alternativas de verdade, e uma foi escolhida por motivos específicos.

Se faltar alguma das três, não crie ADR. A decisão fica registrada só na seção "Decisões" da análise.

### O que costuma se qualificar

- **Forma da arquitetura:** "banco por tenant, em dois servidores".
- **Escolhas de tecnologia com aprisionamento (lock-in):** banco, ORM, mecanismo de autenticação.
- **Decisões de fronteira e escopo:** "o autenticador é dono dos usuários; os tenants só guardam o id do usuário".
- **Desvios intencionais do caminho óbvio:** qualquer coisa que um leitor razoável presumiria ao contrário.
- **Restrições que não aparecem no código.**
- **Alternativas rejeitadas por motivos não óbvios.**
