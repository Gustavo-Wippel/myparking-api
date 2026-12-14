# 0013: O autenticador só autentica; o cadastro do Usuário na Empresa mora no banco dela

- **Status:** aceito
- **Data:** 2026-12-14
- **Decidido por:** Gustavo
- **Análise de origem:** [003](../analises/003-autenticacao.md)
- **Complementa:** [0001](0001-banco-por-empresa.md) (que previa **Usuários** e **Vínculos** no autenticador)

## Contexto e problema
A análise 001 combinou que o autenticador guardaria **Usuário**, **Empresa** e **Vínculo** com o **Perfil**, e o banco da **Empresa** só a atribuição **Operador**↔**Unidade**. No ciclo de autenticação, o Gustavo propôs outra divisão: "o autenticador cuida da autenticação; o perfil do usuário vai ser por tenant". Era preciso decidir onde mora cada dado e como manter dois bancos coerentes sem uma transação que cubra os dois.

## Fatores de decisão
- O "quem fez" (**Check-in**, **Checkout**) precisa de integridade: uma chave estrangeira só existe dentro do mesmo banco.
- O login do **Consultor** precisa listar as **Empresas** dele sem abrir o banco de todas.
- Uma falha no meio de uma operação que toca os dois bancos não pode deixar ninguém com mais acesso do que deveria.

## Opções consideradas
1. Tudo no autenticador: **Usuário**, **Vínculo** e **Perfil** (análise 001)
2. **O autenticador só autentica; os detalhes do Vínculo moram no banco da Empresa**
3. Tudo no banco da **Empresa**

## Decisão
Escolhida: **opção 2**.

| Autenticador | Banco da **Empresa** |
|---|---|
| **Usuário**: e-mail, hash da senha, bloqueio, tokens de **Convite** e redefinição | O cadastro do **Usuário** na **Empresa**: nome, **Perfil**, **Unidades** atribuídas, ativo ou inativo |
| **Vínculo**, só a existência ("o **Usuário** X pode entrar na **Empresa** Y") | |
| **Sessão** | |

- O login lê o **Perfil** e o nome no banco da **Empresa** escolhida, com o usuário de banco dela ([0004](0004-menor-privilegio-nos-bancos.md)), e os coloca no JWT.
- **Ordem "segura na falha"** (não há transação entre os dois bancos):
  - **Cadastrar:** confere no autenticador se o e-mail está livre; grava o cadastro no banco da **Empresa** (com o id do **Usuário** gerado pela API); grava **Usuário** e **Vínculo** no autenticador; envia o **Convite**. Se cair no meio, sobra um cadastro sem **Vínculo**, que não dá acesso a nada; a nova tentativa o reaproveita.
  - **Revogar e mudar Perfil:** encerra as **Sessões** (e, na revogação, apaga o **Vínculo**) no autenticador primeiro; depois muda o banco da **Empresa**. Se cair no meio, o pior caso é o **Usuário** entrar de novo com o **Perfil** antigo.
  - O cadastro na **Empresa** nunca é apagado: as **Estadias** apontam para ele. Revogar o marca como inativo.

### Consequências
- **Boas:** o "quem fez" ganha chave estrangeira de verdade; o autenticador guarda o mínimo de dados pessoais; o nome é gerido pela própria **Empresa**.
- **Ruins (e como lidamos com elas):**
  - Operações em dois bancos sem atomicidade. Mitigação: a ordem acima, testada com uma falha simulada entre os dois passos.
  - O **Consultor** tem um cadastro em cada **Empresa** (o nome pode divergir entre elas). Aceito.
  - **Limitação conhecida:** um **Usuário** que já teve **Vínculo** e foi desligado não pode ser cadastrado de novo, nem na mesma **Empresa** nem em outra (cai no `500` da [0015](0015-nao-revelar-se-um-email-existe.md)). Fica como melhoria futura, a pedido do Gustavo.

## Prós e contras das opções
### Tudo no autenticador
- Bom, porque o login lê tudo de um banco só e não há operações em dois bancos.
- Ruim, porque o "quem fez" na **Estadia** fica sem chave estrangeira (o **Usuário** mora em outro banco), e o autenticador guarda dados que são da **Empresa**.

### O autenticador só autentica
- Bom, porque o "quem fez" tem integridade e cada **Empresa** gere o cadastro do seu pessoal.
- Ruim, porque cadastrar, revogar e mudar **Perfil** tocam dois bancos sem transação.

### Tudo no banco da Empresa
- Bom, porque não há dados pessoais no autenticador.
- Ruim, porque o login precisaria procurar o e-mail no banco de todas as **Empresas** (o **Consultor** pode estar em várias), e o e-mail único na plataforma (RN-01) ficaria impossível de garantir.

## Referências
- [Microsoft: Compensating Transaction pattern](https://learn.microsoft.com/en-us/azure/architecture/patterns/compensating-transaction)
- [PostgreSQL 17: Two-Phase Transactions (PREPARE TRANSACTION)](https://www.postgresql.org/docs/17/sql-prepare-transaction.html)
