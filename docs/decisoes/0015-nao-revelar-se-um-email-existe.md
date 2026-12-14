# 0015: Não revelar se um e-mail existe; respostas de autenticação

- **Status:** aceito
- **Data:** 2026-12-14
- **Decidido por:** Gustavo
- **Análise de origem:** [003](../analises/003-autenticacao.md)
- **Complementa:** [0005](0005-respostas-de-erro-de-empresa.md) (tabela de erros)

## Contexto e problema
Login, "esqueci minha senha" e cadastro de **Usuário** recebem um e-mail. Se a resposta (o texto, o status ou o **tempo**) muda conforme o e-mail existe ou não, um atacante descobre quais e-mails estão cadastrados e concentra neles a força bruta ou o phishing (enumeração de usuários). Era preciso definir as respostas, o bloqueio por tentativas e o que acontece no cadastro de um e-mail já usado.

## Fatores de decisão
- O OWASP pede mensagem genérica no login, mesmo tempo de resposta e contador de tentativas pela conta (não pelo IP).
- O **Gestor** precisa de algum retorno ao cadastrar um e-mail que não pode ser usado.
- Uma **Empresa** suspensa recebe uma mensagem clara ([0005](0005-respostas-de-erro-de-empresa.md)).

## Opções consideradas
Para o cadastro de um e-mail já usado:
1. `409 EMAIL_IN_USE`
2. `202 Accepted` genérico, sem criar
3. **`500`**

## Decisão
**Login:**
- Toda falha responde `401 INVALID_CREDENTIALS`, "E-mail ou senha incorretos.": senha errada, e-mail inexistente, e-mail bloqueado ou **Usuário** sem **Vínculo**.
- Só com a senha **certa** a situação da **Empresa** é revelada: `403 TENANT_SUSPENDED` ou `503 TENANT_UNAVAILABLE`. Quem acertou a senha é o próprio **Usuário**.
- **Bloqueio:** 5 falhas seguidas com o mesmo e-mail, exista ele ou não, recusam esse e-mail por 15 minutos (com a mesma resposta, mesmo com a senha certa). A contagem guarda o **hash** do e-mail em minúsculas, nunca o texto, e é apagada quando os 15 minutos passam.

**Tempo:** login, cadastro de **Usuário** e pedido de redefinição respondem em **no mínimo 200 ms** (ideia do Gustavo), somados ao hash falso que o Spring calcula quando o e-mail não existe.

**Redefinição de senha:** sempre "Se o e-mail estiver cadastrado, você receberá um link."

**Cadastro de um e-mail já usado:** escolhida a **opção 3**, `500`, quando o e-mail tem um **Vínculo** ativo incompatível (RN-02). Uma sobra de cadastro que falhou no meio é reaproveitada, sem `500` ([0013](0013-autenticador-so-autentica.md)).

**Novos erros de autenticação**, que completam a tabela da [0005](0005-respostas-de-erro-de-empresa.md):

| Situação | Status | Código |
|---|---|---|
| Login falhou | `401` | `INVALID_CREDENTIALS` |
| Sem **Sessão**, **Sessão** vencida ou encerrada | `401` | `UNAUTHENTICATED` |
| **Perfil** sem permissão para a ação | `403` | `ACCESS_DENIED` |
| Chave da plataforma (`PLATFORM_KEY_INVALID`) | (sai) | a chave `X-Platform-Key` deixa de existir |

### Consequências
- **Boas:** nenhuma resposta do login ou da redefinição revela se o e-mail existe; o bloqueio não guarda e-mails de quem nem é **Usuário** e não cresce sem limite.
- **Ruins (e como lidamos com elas):**
  - Um atacante pode trancar o **Gestor** de propósito errando a senha dele 5 vezes (negação de serviço dirigida). Aceito; o "esqueci minha senha" continua funcionando.
  - O tempo mínimo só protege se ficar folgado acima do tempo normal (o Argon2id leva de 50 a 100 ms); se o banco ficar lento, a diferença volta a aparecer.
  - **No cadastro, o `500` não esconde o e-mail:** `201` para e-mail novo e `500` para e-mail usado ainda revelam a diferença, só para **Gestores** autenticados. E o `500` significa "bug" no resto da API: o `GlobalExceptionHandler` registra `ERROR` com *stack trace*. Para não disparar alertas falsos, este caso precisa de um tratamento próprio, que responde `500` sem registrar como bug. A recomendação foi o `409`, a convenção do projeto (T4.3 do plano 002).
  - Um **Usuário** desligado não pode ser recadastrado (limitação registrada na [0013](0013-autenticador-so-autentica.md)).

## Prós e contras das opções
### 409 EMAIL_IN_USE
- Bom, porque o **Gestor** entende o problema, segue a convenção do projeto e o vazamento fica restrito a **Gestores** autenticados, com log (como Slack, GitHub e Google Workspace nos convites).
- Ruim, porque confirma que o e-mail existe.

### 202 Accepted genérico
- Bom, porque não revela nada.
- Ruim, porque o **Gestor** fica sem saber por que o **Operador** não foi criado.

### 500
- Bom, na visão do Gustavo, porque não dá um código específico para "e-mail em uso".
- Ruim, porque ainda revela a diferença (`201` × `500`) e mistura um caso de negócio com os erros de bug.

## Referências
- [OWASP: Authentication Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Authentication_Cheat_Sheet.html)
- [OWASP: Forgot Password Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Forgot_Password_Cheat_Sheet.html)
- [Spring Security 7: Password Storage](https://docs.spring.io/spring-security/reference/features/authentication/password-storage.html)
