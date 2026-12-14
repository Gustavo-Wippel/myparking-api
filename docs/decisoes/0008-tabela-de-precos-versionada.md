# 0008: Versionar a Tabela de preços e cobrar pela versão vigente no Check-in

- **Status:** aceito
- **Data:** 2026-12-10
- **Decidido por:** Gustavo
- **Análise de origem:** [002](../analises/002-check-in-checkout.md) (D8, D9, RN-09, RN-10)

## Contexto e problema
O **Gestor** pode mudar a **Tabela de preços** de uma **Unidade** a qualquer momento, inclusive com veículos lá dentro. Era preciso decidir qual preço vale para uma **Estadia** que começou antes da mudança e terminou depois. A escolha define o modelo de dados da tabela, e trocá-la depois exigiria migrar as **Estadias** já gravadas.

## Fatores de decisão
- O **Cliente** deve pagar o preço que estava anunciado quando entrou (CDC: informação prévia do preço).
- O valor de uma **Estadia** encerrada nunca pode mudar depois, nem se a tabela mudar.
- O Gustavo quer, no futuro, **regras dinâmicas** por região e por temporada do ano.
- Simplicidade: é um projeto de PDI, e o cálculo precisa ser testável sem banco.

## Opções consideradas
1. Tabela versionada: cada mudança cria uma versão nova, e a **Estadia** guarda a versão vigente no **Check-in**
2. Uma tabela só, sobrescrita; vale a tabela do momento do **Checkout**
3. Uma tabela só, sobrescrita, com uma cópia de todos os valores da tabela dentro de cada **Estadia**

## Decisão
Escolhida: **opção 1**, porque protege o **Cliente**, preserva o histórico sem duplicar valores em cada **Estadia** e é a base natural das temporadas (uma versão com período de vigência).

- Mudar a tabela **acrescenta** uma versão, vigente a partir do momento da gravação; versões antigas nunca são alteradas.
- O **Check-in** registra a versão vigente; o **Checkout** calcula com ela.
- O cálculo é uma regra de domínio pura (tabela, entrada, saída → valor), sem interface de *Strategy* por enquanto: uma abstração com uma implementação só seria especulativa (YAGNI). Quando a segunda regra chegar, a *Strategy* é extraída a partir desse cálculo isolado.

### Consequências
- **Boas:** o preço cobrado é o anunciado na entrada; o histórico das tabelas fica auditável ("quanto custava em março?"); a temporada vira só um campo de vigência a mais.
- **Ruins (e como lidamos com elas):**
  - Uma tabela a mais e uma consulta a mais ("qual é a versão vigente?") no **Check-in**: é uma busca indexada pela versão mais recente da **Unidade**.
  - As versões crescem para sempre: o volume é mínimo (algumas mudanças por ano por **Unidade**).

## Prós e contras das opções
### Tabela versionada
- Bom, porque o **Cliente** paga o preço da entrada e nada do passado muda.
- Bom, porque prepara as regras por temporada sem antecipar o código delas.
- Ruim, porque exige o conceito de "versão vigente" e uma tabela a mais.

### Tabela sobrescrita, vale a da saída
- Bom, porque é o modelo mais simples.
- Ruim, porque o **Cliente** paga um preço que não viu ao entrar.
- Ruim, porque recalcular uma **Estadia** antiga daria outro valor.

### Tabela sobrescrita, com cópia dos valores na Estadia
- Bom, porque cada **Estadia** carrega tudo de que precisa.
- Ruim, porque duplica os cinco valores (por tipo de veículo) em cada **Estadia** e perde o histórico da tabela em si.

## Referências
- [Análise 002, D8 e D9](../analises/002-check-in-checkout.md)
