# 0009: Representar dinheiro com BigDecimal e duas casas, sem arredondamento

- **Status:** aceito
- **Data:** 2026-12-10
- **Decidido por:** Gustavo
- **Análise de origem:** [002](../analises/002-check-in-checkout.md) (D11, D32, RN-11, RN-13)

## Contexto e problema
O MyParking passa a calcular e gravar valores em reais: os da **Tabela de preços** e o valor cobrado no **Checkout**. Era preciso escolher o tipo no Java e no Postgres, a precisão e se haveria arredondamento. Trocar o tipo ou a escala de colunas com dinheiro depois exige migrar dados e revisar todos os cálculos.

## Fatores de decisão
- O valor cobrado precisa ser exato: centavo nenhum pode aparecer ou sumir.
- Não existe fração de centavo para cobrar.
- As regras deste ciclo só somam valores da tabela e os multiplicam por inteiros (**Frações**, períodos de 24h).
- É um projeto de PDI: a simplicidade é preferida quando não muda o resultado.

## Opções consideradas
1. `BigDecimal` e `numeric` com 2 casas em tudo, sem arredondamento
2. `BigDecimal` com 4 casas na tabela e 2 no valor cobrado, arredondando o total uma vez (`HALF_UP`)
3. Centavos em `long` e `bigint`
4. `double` e `double precision`

## Decisão
Escolhida: **opção 1**. Com as regras deste ciclo, o valor de uma **Estadia** é sempre uma soma exata de valores da tabela; com duas casas na tabela, nunca há o que arredondar.

- Tabela: `numeric(10,2)`, de R$ 0,00 a R$ 9.999,99 por campo (validado com `400`).
- Valor cobrado: `numeric(12,2)`, com folga para **Estadias** longas.
- No Java, `BigDecimal` criado a partir de texto e comparado com `compareTo`.
- **Simplificação consciente do PDI:** o Gustavo considerou 4 casas (opção 2). Com elas, a tabela poderia ter R$ 3,3333 por **Fração**, e o total precisaria de uma regra de arredondamento. Num sistema real, desconto percentual, imposto, rateio ou preços com mais casas exigiriam essa regra (modo, escala e momento de arredondar). Aqui nenhum desses casos existe, e a decisão deve ser revista quando o primeiro aparecer.

### Consequências
- **Boas:** valores exatos, sem regra de arredondamento para errar; testes simples (o valor esperado é uma soma).
- **Ruins (e como lidamos com elas):**
  - Preços com mais de duas casas não são aceitos: é aceito, porque o real só tem centavos.
  - Um desconto percentual no futuro reabre a decisão: registrado aqui como gatilho para revisão.

## Prós e contras das opções
### BigDecimal com 2 casas, sem arredondamento
- Bom, porque é exato e é o padrão de mercado.
- Bom, porque não há regra de arredondamento neste ciclo.
- Ruim, porque não serve, sem revisão, para percentuais.

### 4 casas na tabela, 2 no valor cobrado
- Bom, porque já prepara percentuais e preços fracionados.
- Ruim, porque obriga a escolher e testar um arredondamento sem necessidade real hoje.

### Centavos em long
- Bom, porque é rápido e não tem armadilha de escala.
- Ruim, porque tudo vira `1000` e a formatação se espalha pelo código.

### double
- Ruim, porque `0.1 + 0.2` dá `0.30000000000000004`: inaceitável para dinheiro.

## Referências
- [Análise 002, D11 e D32](../analises/002-check-in-checkout.md)
- [PostgreSQL 17: tipos numéricos](https://www.postgresql.org/docs/17/datatype-numeric.html)
- [Java 21: BigDecimal (Javadoc)](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/math/BigDecimal.html)
