# Análise 003: Autenticação, Sessões e Perfis (JWT)

- **Status:** aprovada
- **Data:** 2026-12-13 (revisada em 2026-12-14)
- **ADRs relacionados:** [0011](../decisoes/0011-jwt-com-sessao-no-banco.md), [0012](../decisoes/0012-jwt-em-cookie-httponly.md), [0013](../decisoes/0013-autenticador-so-autentica.md), [0014](../decisoes/0014-admin-com-acesso-a-todas-as-empresas.md), [0015](../decisoes/0015-nao-revelar-se-um-email-existe.md), [0016](../decisoes/0016-senhas-argon2id-e-regras.md)
- **Glossário:** [GLOSSARY.md](../../GLOSSARY.md), seção "Pessoas" (**Usuário**, **Sessão**, **Vínculo**, **Perfil**, **Convite**)

## 1. Objetivo

Hoje a **Empresa** de uma requisição vem do header `X-Tenant-ID`, que qualquer um pode trocar, e por isso só existe nos perfis `dev` e `test`; fora deles, a API não atende nenhuma **Empresa**. A plataforma é protegida por uma chave provisória (`X-Platform-Key`). Ninguém se identifica: não se sabe quem fez um **Check-in**.

Este ciclo resolve três coisas: **autenticação** (saber quem é o **Usuário**), **isolamento real** (a **Empresa** sai de dentro de um token assinado pela API, e não de um header) e **autorização** (o **Perfil** decide o que cada um pode fazer). Com ele, a API pode ir para fora do `dev`.

## 2. O que o Gustavo quer aprender

O Gustavo deixou claro (D8) que o objetivo **não é treinar autenticação em si**, e sim arquitetura de banco e regras de negócio. Ao final do ciclo, ele deve saber explicar e demonstrar:

1. **JWT por dentro:** o que vai no token (*claims*), por que a assinatura impede a falsificação e por que um JWT assinado não é secreto.
2. **Por que este JWT consulta o banco:** a regra de revogação imediata (D4) tira a vantagem *stateless* do JWT; a **Sessão** no banco é a "lista da portaria" que permite encerrar um acesso na hora.
3. **Arquitetura de dados entre dois bancos:** o que mora no autenticador e o que mora no banco da **Empresa** (D19), e como manter os dois coerentes sem transação distribuída (a ordem "segura na falha").
4. **Ataques clássicos e as defesas escolhidas:** enumeração de e-mails (mensagem genérica e tempo mínimo de resposta), força bruta (bloqueio), XSS (cookie `HttpOnly`), CSRF (`SameSite` e o token do Spring), *Host header injection* (link do e-mail vindo da configuração).
5. **Autorização como regra de negócio:** a matriz de permissões (RN-14) e o **Operador** restrito às suas **Unidades**, testados a partir da própria matriz.

## 3. Estado atual

**Já existe:**
- `TenantResolver` (interface) com duas implementações: `HeaderTenantResolver` (`dev` e `test`) e `NoTenantResolver` (fora deles: nenhuma requisição tem **Empresa**). O comentário já diz que, neste ciclo, a origem passa a ser "a **Empresa** do JWT".
- `TenantFilter`: valida o slug, consulta o status da **Empresa** no autenticador **a cada requisição, sem cache** (revisão da D10 da análise 001) e responde `400 TENANT_REQUIRED`, `403`, `403 TENANT_SUSPENDED` ou `503 TENANT_UNAVAILABLE`.
- `PlatformKeyFilter`: protege `/platform/**` com a chave `X-Platform-Key` (D12 da análise 001, "temporária e será descartada").
- `GlobalExceptionHandler` com `ProblemDetail`, `code` e `requestId` em toda resposta de erro; `requestId` e `tenant` no MDC dos logs.
- Os testes de integração (Testcontainers) passam o `X-Tenant-ID` em todas as chamadas, por um helper (`call(...)`) do `AbstractIntegrationTest`.

**Regras já combinadas na análise 001 que este ciclo muda:**
- "O autenticador guarda **Usuário**, **Empresa** e **Vínculo**" → o autenticador guarda só o necessário para autenticar; o **Perfil**, o nome e as **Unidades** do **Usuário** passam a morar no banco da **Empresa** (D19).
- "O **Admin da plataforma** não acessa dados operacionais das **Empresas**" → o **Admin** pode atuar em qualquer **Empresa** (D18), por questão contratual.

**Falta:** **Usuário**, **Vínculo**, **Sessão**, login, logout, a validação do token, a autorização por **Perfil**, o cadastro de **Usuários**, o envio de e-mail (convite e "esqueci minha senha") e o "quem fez" nas **Estadias**.

## 4. Escopo

- **Dentro:**
  - Login com e-mail e senha, escolha da **Empresa** (**Consultor** e **Admin**), logout, "quem sou eu".
  - **Sessão** no banco do autenticador e JWT assinado num cookie `HttpOnly`, com proteção contra CSRF.
  - Encerramento imediato de **Sessões** (revogação de **Vínculo**, mudança de **Perfil**, troca e redefinição de senha).
  - **Perfis** e a matriz de permissões em todos os endpoints existentes, incluindo a atribuição **Operador**↔**Unidade**.
  - Cadastro: o **Admin** cadastra o primeiro **Gestor** de uma **Empresa**; o **Gestor** cadastra **Operadores** e concede **Vínculo** a **Consultores**; mudar **Perfil**; revogar **Vínculo**.
  - **Convite** por e-mail para definir a primeira senha e "esqueci minha senha", com o Mailpit no `dev`.
  - Troca de senha pelo próprio **Usuário**; regras de senha; bloqueio por tentativas.
  - "Quem fez" no **Check-in**, no **Checkout** e nas mudanças de status de **Empresa**.
  - Primeiro **Admin** criado na subida a partir de variáveis de ambiente.
  - Saem o `X-Tenant-ID` (de todos os perfis) e a `X-Platform-Key`; os testes passam a fazer login de verdade.
- **Fora (fica para depois):**
  - **Front** (próximo ciclo): ao receber `401`, levar à tela de login; ao receber `403`, mostrar a mensagem e manter o **Usuário** logado (D26).
  - **MFA** para todos (melhoria futura pedida pelo Gustavo).
  - **Redis** para as **Sessões** (melhoria futura; ver D8).
  - Recusar senhas vazadas pela API do *Have I Been Pwned* (o Spring Security 7 já traz o `CompromisedPasswordChecker`).
  - Refresh token, limite por inatividade, login social e SSO.
  - Cadastro de outros **Admins**, listagem das próprias **Sessões** ("onde estou logado") e auditoria de leituras.
  - **Recadastrar quem já teve Vínculo** (o **Operador** desligado de uma **Empresa** que vai trabalhar em outra, ou que volta para a mesma): neste ciclo cai no `500` da RN-11. Melhoria futura, a pedido do Gustavo (revisão, Q9).
  - Troca de e-mail do **Usuário** e aviso por e-mail ao **Consultor** quando ganha um **Vínculo** novo.

## 5. Requisitos

### Funcionais
- **RF-01:** `POST /auth/login` com e-mail e senha. Com um **Vínculo** só, abre a **Sessão** e devolve o JWT num cookie `HttpOnly`. Com mais de um (o **Consultor**) ou para o **Admin**, devolve as **Empresas** disponíveis e um tíquete; um segundo passo, com o tíquete e a **Empresa** escolhida (ou "Plataforma", para o **Admin**), abre a **Sessão** (RN-06).
- **RF-02:** `POST /auth/logout` encerra a **Sessão** atual e apaga o cookie.
- **RF-03:** `GET /auth/me` devolve quem é o **Usuário**, a **Empresa** da **Sessão**, o **Perfil** e o vencimento da **Sessão** (para o front).
- **RF-04:** `PUT /auth/password` troca a senha do próprio **Usuário**, pedindo a senha atual.
- **RF-05:** `POST /auth/password-reset` pede o link de redefinição ("esqueci minha senha").
- **RF-06:** `POST /auth/password-reset/confirm` define a senha a partir do link (serve ao **Convite** e à redefinição).
- **RF-07:** O **Admin** cadastra o primeiro **Gestor** de uma **Empresa**, que recebe um **Convite**.
- **RF-08:** O **Gestor** cadastra **Operadores** e concede **Vínculo** a **Consultores** da própria **Empresa**.
- **RF-09:** O **Gestor** lista os **Usuários** da **Empresa**, muda o **Perfil** de um **Vínculo** e revoga **Vínculos**.
- **RF-10:** O **Gestor** atribui e retira **Unidades** de um **Operador**.
- **RF-11:** Todos os endpoints de **Empresa** existentes (**Unidades**, **Tabela de preços**, **Estadias**) passam a exigir **Sessão** e a respeitar a matriz (RN-14).
- **RF-12:** O **Check-in** e o **Checkout** registram quem fez; a **Estadia** devolve o nome de quem fez cada um.
- **RF-13:** As mudanças de status de **Empresa** registram o **Admin** que as fez.
- **RF-14:** Na subida, se não existir nenhum **Admin**, a API cria um a partir de variáveis de ambiente.

### Regras de negócio
- **RN-01:** O e-mail identifica o **Usuário** e é único na plataforma inteira, comparado sem diferenciar maiúsculas de minúsculas.
- **RN-02:** Só o **Consultor** pode ter **Vínculo** com mais de uma **Empresa**. **Gestor** e **Operador** têm um **Vínculo** só.
- **RN-03:** Toda falha de login responde **"E-mail ou senha incorretos."**, com o mesmo status, seja senha errada, e-mail inexistente, e-mail bloqueado ou **Usuário** sem **Vínculo**. E-mail e senha são sempre validados juntos. Só com a senha **certa** a situação da **Empresa** é revelada: `403 TENANT_SUSPENDED` ou `503 TENANT_UNAVAILABLE` (ADR 0005), porque quem acertou a senha é o próprio **Usuário**.
- **RN-04:** Depois de **5 falhas** de login seguidas para o mesmo e-mail, exista ele ou não, novas tentativas com esse e-mail são recusadas por **15 minutos** (com a mesma mensagem da RN-03, mesmo com a senha certa). Um login certo zera a contagem. A contagem guarda o hash do e-mail em minúsculas, nunca o texto, e é apagada quando os 15 minutos passam.
- **RN-05:** Login, cadastro de **Usuário** e pedido de redefinição de senha respondem em **no mínimo 200 ms**, para que o tempo de resposta não revele se o e-mail existe.
- **RN-06:** Uma **Sessão** vale para uma **Empresa** só (ou para a "Plataforma", no caso do **Admin**). Depois de validar e-mail e senha, a API mostra as **Empresas** `ACTIVE` do **Usuário**; com uma só, entra direto. A escolha usa um tíquete de uso único que vale 2 minutos, para não pedir a senha de novo. Se a única **Empresa** estiver suspensa, vale a RN-03 (`TENANT_SUSPENDED`). Trocar de **Empresa** exige um novo login, com a senha, e um novo login encerra a **Sessão** anterior do mesmo navegador.
- **RN-07:** Uma **Sessão** vence **4 horas** depois do login, esteja em uso ou não. O logout a encerra antes.
- **RN-08:** Encerramentos imediatos (a próxima requisição já recebe `401`):
  - revogar o **Vínculo** encerra as **Sessões** do **Usuário** naquela **Empresa**;
  - mudar o **Perfil** encerra as **Sessões** do **Usuário** naquela **Empresa**;
  - redefinir a senha (pelo link) encerra todas as **Sessões** do **Usuário**;
  - trocar a senha encerra todas as **Sessões** do **Usuário**, menos a atual.
  - (A suspensão de **Empresa** já recusa na hora, pelo `TenantFilter`.)
- **RN-09:** O **Admin** concede e revoga o **Vínculo** de **Gestores**; o **Gestor** concede e revoga os de **Operadores** e **Consultores** da própria **Empresa**. Não existe "desativar **Usuário**": um **Usuário** sem nenhum **Vínculo** não consegue entrar. Se uma **Empresa** ficar sem **Gestor**, o **Admin** cadastra outro.
- **RN-10:** O **Perfil** de um **Vínculo** muda no lugar, por quem concede aquele **Vínculo** (RN-09). A mudança é recusada se violar a RN-02 (ex.: tornar **Operador** um **Consultor** que tem **Vínculo** com outra **Empresa**).
- **RN-11:** Cadastro de **Usuário** pelo e-mail:
  - e-mail novo: cria o cadastro na **Empresa**, o **Usuário** e o **Vínculo**, e envia um **Convite** (`201`);
  - e-mail que só existe no banco da **Empresa** (sobra de um cadastro que falhou no meio, RN-19): reaproveita o cadastro e envia o **Convite** (`201`);
  - e-mail de um **Consultor** existente, ao conceder **Vínculo** de **Consultor**: cria o **Vínculo**, sem **Convite** (a senha continua a dele) (`201`);
  - qualquer outro e-mail já usado, inclusive o de quem já teve **Vínculo** e foi desligado: `500` (D15; o recadastro é melhoria futura).
  - Ninguém define a senha de outra pessoa.
- **RN-12:** **Convite** e redefinição usam um link com token aleatório, de uso único, guardado só como hash. O **Convite** vence em **24 horas** e pode ser reenviado pelo **Gestor** (o anterior deixa de valer); a redefinição vence em **30 minutos**. O pedido de redefinição responde sempre "Se o e-mail estiver cadastrado, você receberá um link", envia no máximo **3 e-mails por hora** para o mesmo endereço (o excesso é descartado em silêncio) e monta o link com o endereço da configuração, nunca com o header `Host` da requisição. A página do link responde com `Referrer-Policy: no-referrer` (requisito do front), e a API troca o token pela senha nova numa única chamada.
- **RN-13:** A senha tem de **15 a 64 caracteres**, com pelo menos **uma letra maiúscula, um número e um caractere especial**, aceita espaços e acentos e não pode estar na lista de senhas comuns do projeto.
- **RN-14:** Matriz de permissões:

  | Ação | **Gestor** | **Operador** | **Consultor** | **Admin** |
  |---|---|---|---|---|
  | **Unidades**: criar e editar | ✅ | ❌ | ❌ | ✅ |
  | **Unidades**: ver | ✅ todas | ✅ só as dele | ✅ todas | ✅ |
  | **Tabela de preços**: definir | ✅ | ❌ | ❌ | ✅ |
  | **Tabela de preços**: ver | ✅ | ✅ das **Unidades** dele | ✅ | ✅ |
  | **Check-in** e **Checkout** | ✅ | ✅ nas **Unidades** dele | ❌ | ✅ |
  | **Estadias**: ver | ✅ | ✅ das **Unidades** dele | ✅ | ✅ |
  | **Usuários**: cadastrar, mudar **Perfil**, revogar, atribuir **Unidades** | ✅ (**Operadores** e **Consultores**) | ❌ | ❌ | ✅ (todos) |
  | **Empresas**: cadastrar, suspender, reativar | ❌ | ❌ | ❌ | ✅ |

- **RN-15:** O **Operador** só alcança as **Unidades** atribuídas a ele. Uma **Unidade** que não é dele responde `404`, como uma inexistente (a regra da T5.1 do plano 002). Sem **Unidade** atribuída, ele entra, mas as listas vêm vazias.
- **RN-16:** O **Admin** atua na "Plataforma" ou em qualquer **Empresa**, com os poderes do **Gestor** nela. Na primeira vez que entra numa **Empresa**, ganha um cadastro no banco dela, e as ações dele aparecem como feitas pelo **Admin**. Esse cadastro aparece na lista de **Usuários** do **Gestor**, marcado como "Admin da plataforma", e o **Gestor** não pode revogá-lo nem mudar o **Perfil** dele.
- **RN-17:** O **Check-in** e o **Checkout** registram o cadastro, no banco da **Empresa**, de quem os fez. As mudanças de status de **Empresa** registram o **Admin**.
- **RN-18:** Se não existir nenhum **Admin**, a API cria um na subida, com o e-mail e a senha das variáveis de ambiente.
- **RN-19:** Ordem das gravações nos dois bancos (ADR 0013), para que uma falha no meio nunca dê acesso a mais:
  - **cadastrar:** confere no autenticador se o e-mail está livre; grava o cadastro no banco da **Empresa**; grava **Usuário** e **Vínculo** no autenticador; envia o **Convite**;
  - **revogar** e **mudar Perfil:** encerra as **Sessões** (e, na revogação, apaga o **Vínculo**) no autenticador primeiro; depois muda o banco da **Empresa**;
  - o cadastro na **Empresa** nunca é apagado, porque as **Estadias** apontam para ele: revogar o marca como inativo.

### Não funcionais
- **Isolamento entre tenants:** a **Empresa** de uma requisição passa a vir **só** do JWT, assinado pela API; nenhum header escolhe **Empresa** em perfil nenhum. O token carrega uma **Empresa** só (RN-06), e o `TenantFilter` continua lendo uma. O banco de uma **Empresa** guarda o cadastro dos **Usuários** dela (D19), e o login só lê o banco da **Empresa** escolhida. Um **Gestor** nunca afeta outra **Empresa** (RN-09, RN-10). O `TenantIsolationIT` ganha a prova de que o token de uma **Empresa** não alcança outra, mesmo com o header antigo enviado de propósito.
- **Segurança:**
  - Senhas com Argon2id (D10); JWT HS256 com chave aleatória de 256 bits vinda de variável de ambiente, nunca uma senha (D9).
  - O validador confere assinatura, algoritmo (só HS256), `exp`, `iss`, `aud` e se a **Sessão** está ativa.
  - Cookie `HttpOnly`, `Secure` e `SameSite=Strict`; CSRF com o `csrf.spa()` do Spring Security (D11).
  - Mensagem genérica (RN-03), bloqueio (RN-04) e tempo mínimo (RN-05) contra enumeração e força bruta.
  - Menor privilégio no banco continua: o login lê o banco da **Empresa** com o usuário dela.
- **Logs e observabilidade:** `INFO` para login, logout, **Convite** enviado, senha trocada ou redefinida; `WARN` para falha de login, bloqueio e encerramento de **Sessões** por revogação. O MDC ganha o id do **Usuário**. **Nunca** vão para o log: senha, JWT, token de **Convite** ou de redefinição, nem o e-mail de uma tentativa com e-mail inexistente (minimização, como a placa na D27 da análise 002).
- **Desempenho:**
  - Cada requisição faz uma consulta pela chave primária da **Sessão** no autenticador, além da consulta de status da **Empresa** que já existe; as duas podem virar uma só. Menos de 1 ms cada; o Redis fica como melhoria se a medição mostrar gargalo (D8).
  - O Argon2id usa cerca de 19 MiB por login; muitos logins simultâneos somam memória. O tempo mínimo (RN-05) vale só para login, cadastro e pedido de redefinição.

## 6. Conceitos

**JWT (*JSON Web Token*).** Um texto em três partes separadas por ponto: `cabeçalho.conteúdo.assinatura`, cada uma em Base64URL. O cabeçalho diz o algoritmo (`{"alg":"HS256"}`); o conteúdo traz as *claims*, que são afirmações como "o **Usuário** é o 42" (`sub`), "a **Sessão** é a 4f2a" (`sid`), "vale até as 18h" (`exp`), "quem emitiu foi o MyParking" (`iss`) e "é para a API do MyParking" (`aud`). A assinatura é calculada sobre as duas primeiras partes com uma chave que só a API conhece: mudar uma letra do conteúdo invalida a assinatura. **Assinado não é cifrado**: qualquer um que tenha o token lê o conteúdo (cole um JWT no jwt.io para ver). Por isso nada sensível vai dentro dele.

**HMAC (HS256) e assinatura assimétrica (ES384, RS256).** No HMAC, a mesma chave secreta assina e confere, como um carimbo que só a API tem. Na assimétrica, uma chave privada assina e uma pública confere: serve quando outros serviços precisam validar sem poder emitir. Aqui a mesma API emite e valida, por isso HS256 (D9). A chave precisa ter pelo menos 256 bits aleatórios: uma senha "bonita" como chave permite descobrir a chave por tentativa (RFC 8725).

***Stateless* e *stateful*.** Um token *stateless* é conferido só pela assinatura, sem consultar nada: barato, mas impossível de cancelar antes do vencimento (o "crachá sem portaria"). Com a regra de revogação imediata, cada requisição consulta a **Sessão** no banco (a "lista da portaria"): o sistema fica *stateful*. A crítica de mercado a essa combinação é "um id de sessão vestido de JWT"; a resposta deste projeto é que o JWT carrega **Empresa** e **Perfil** assinados, e a **Sessão** só responde "ainda vale?".

**Cookie `HttpOnly`, `Secure` e `SameSite`.** Um cookie `HttpOnly` é enviado pelo navegador em toda requisição, mas o JavaScript da página não consegue lê-lo: um script malicioso não leva o token embora. `Secure` faz o cookie só viajar em HTTPS. `SameSite=Strict` faz o navegador não enviá-lo quando a requisição nasce em outro site.

**XSS (*Cross-Site Scripting*).** Um script de terceiros rodando na página (por exemplo, um campo que mostra HTML sem escapar). Com o token num lugar que o JavaScript lê (`localStorage`, `sessionStorage`), o script rouba o token e o usa de outra máquina. Com `HttpOnly`, o script ainda age enquanto a página está aberta, mas não leva o token.

**CSRF (*Cross-Site Request Forgery*).** O outro lado do cookie: como o navegador envia o cookie sozinho, um site malicioso pode fazer o navegador da vítima disparar um `POST` para a nossa API, e o cookie vai junto. As defesas: `SameSite=Strict` e o token CSRF do Spring (o `csrf.spa()` grava um cookie `XSRF-TOKEN` que o front lê e devolve no header `X-XSRF-TOKEN`; um site de fora não consegue ler esse cookie, então não consegue montar o header).

**Hash de senha e Argon2id.** A senha nunca é guardada; guarda-se um *hash*, uma função de mão única: dá para conferir uma senha, não para voltar dela. Hashes rápidos (SHA-256) são ruins para senha, porque uma placa de vídeo testa bilhões por segundo. O Argon2id é lento de propósito e gasta memória (*memory-hard*), o que encarece o ataque com placas de vídeo. Cada hash leva um *salt* aleatório, para que duas senhas iguais gerem hashes diferentes. O `DelegatingPasswordEncoder` do Spring grava o algoritmo junto (`{argon2}...`), o que permite trocar de algoritmo no futuro sem invalidar as senhas antigas.

**Enumeração de usuários e ataque de tempo (*timing attack*).** Se o login responde "e-mail não encontrado" num caso e "senha errada" no outro, um atacante descobre quais e-mails existem e concentra o ataque neles. O mesmo vale para o **tempo**: conferir uma senha com Argon2 leva ~80 ms; se o e-mail não existe e a API responde em 2 ms, a diferença revela o mesmo. As defesas: mensagem única (RN-03), o hash falso que o Spring calcula quando o e-mail não existe e o tempo mínimo de resposta (RN-05). O tempo mínimo só funciona se ficar folgado acima do tempo normal: se o trabalho real passar dele, a diferença volta a aparecer.

**Força bruta e bloqueio (*lockout*).** Tentar senhas em sequência até acertar. O bloqueio por conta (e não por IP, que o atacante troca) para isso, mas abre outro ataque: errar de propósito a senha do **Gestor** para trancá-lo (negação de serviço dirigida). O OWASP cita esse trade-off; aqui o risco foi aceito (D13).

**`401` e `403`.** `401 Unauthorized`, apesar do nome, quer dizer "não sei quem você é" (sem **Sessão**, **Sessão** vencida ou encerrada): o front leva ao login. `403 Forbidden` quer dizer "sei quem você é, mas você não pode fazer isso" (um **Consultor** tentando um **Check-in**): o front mostra a mensagem e mantém o **Usuário** logado.

**Resource Server e a cadeia de filtros do Spring Security.** O Spring Security é uma sequência de filtros que roda antes do controller. O módulo *OAuth2 Resource Server* sabe ler um token, conferir a assinatura e as datas e transformar as *claims* em um usuário autenticado. Ele lê do header `Authorization` por padrão; para ler do cookie, entra um `BearerTokenResolver` nosso (poucas linhas). Ele não tem endpoint de login: esse é nosso, com o `JwtEncoder` do próprio Spring.

**A ordem dos filtros: autenticação antes do `TenantFilter`.** Hoje o `TenantFilter` lê a **Empresa** do header. Com o JWT, ele precisa rodar **depois** dos filtros do Spring Security, porque a **Empresa** vem do token já validado. Se rodar antes, não acha **Empresa** nenhuma; e se alguém "consertar" isso voltando a ler um header, o isolamento quebra em silêncio. O plano fixa a ordem e o `TenantIsolationIT` prova que um header `X-Tenant-ID` enviado de propósito é ignorado.

**Token de uso único (**Convite** e redefinição).** Um valor aleatório longo enviado por e-mail. No banco fica só o hash dele (se o banco vazar, os links não servem), com vencimento e a marca de "usado". Usado uma vez, não vale de novo.

***Host header injection*.** Se a API monta o link do e-mail com o header `Host` da requisição, um atacante pede a redefinição da vítima enviando `Host: site-do-atacante.com`; a vítima recebe um e-mail legítimo do MyParking com o link para o site do atacante e, ao clicar, entrega o token. Por isso o endereço vem da configuração (RN-12).

**Menor privilégio (*least privilege*).** Cada conta com o mínimo necessário. O **Admin** que faz tudo (D18) vai contra esse princípio por decisão contratual: o risco é que uma conta de **Admin** comprometida (phishing, senha reaproveitada) exponha os dados de todas as **Empresas**. O MFA, registrado como melhoria, é a defesa natural.

**Dois bancos sem transação distribuída e a ordem "segura na falha".** Mudar o **Perfil** toca o banco da **Empresa** (o **Perfil**) e o autenticador (as **Sessões**). Não existe uma transação que cubra os dois (isso exigiria *two-phase commit*, que o projeto não usa). A saída é escolher a ordem em que uma falha no meio deixa o sistema num estado **seguro**: encerrar as **Sessões** primeiro, mudar o **Perfil** depois. Se a segunda etapa falhar, o pior caso é o **Usuário** entrar de novo com o **Perfil** antigo; nenhuma **Sessão** fica com mais poder do que deveria. É um raciocínio comum em sistemas distribuídos (*fail-safe ordering*).

***Bootstrap*.** O problema do "primeiro": para entrar é preciso um **Admin**, e para criar um **Admin** é preciso entrar. A saída usual é criar o primeiro a partir de variáveis de ambiente na subida, como o `POSTGRES_PASSWORD` do Postgres e o `KEYCLOAK_ADMIN` do Keycloak.

## 7. Decisões

As decisões de escopo e de regra, fechadas na entrevista:

| | Decisão | Escolha do Gustavo |
|---|---|---|
| D1 | O que o ciclo resolve | Autenticação, **Empresa** vinda do token e autorização por **Perfil**; saem o `X-Tenant-ID` e a `X-Platform-Key` |
| D2 | Quem faz login | **Admin**, **Gestor**, **Operador** e **Consultor** |
| D3 | Como os **Usuários** nascem | O **Admin** cadastra o primeiro **Gestor**; o **Gestor** cadastra **Operadores** e concede **Vínculo** a **Consultores**; o login é o e-mail, único na plataforma (RN-01, RN-11) |
| D4 | Em quanto tempo um corte de acesso vale | **Na hora**, para tudo: "não pode ter brecha; pense num **Gestor** demitido" (RN-08). Recomendação era alguns minutos (o tempo do token curto) com renovação negada na hora |
| D5 | "Desativar **Usuário**" existe? | Não: só se revoga **Vínculo**, e um **Gestor** nunca afeta outra **Empresa** (RN-09) |
| D6 | O **Consultor** e a troca de **Empresa** | Escolhe a **Empresa** no login; trocar exige a senha de novo. Argumento do Gustavo: se a conta for invadida numa **Empresa** sem interesse para o atacante, ele não pula para outra sem a senha (é a reautenticação para ações sensíveis, como o *sudo mode* do GitHub) (RN-06) |
| D7 | O primeiro **Admin** | Criado na subida a partir de variáveis de ambiente (RN-18) |
| D12 | Duração da **Sessão** | 4 horas a partir do login, sem limite por inatividade (RN-07). Recomendação era 12 h (um turno). Consequência aceita: o **Operador** de um turno de 12 h entra de novo duas ou três vezes |
| D14 | O **Perfil** pode mudar? | Sim, no lugar ("o **Vínculo** é o cargo; criar outro seria um processo chato a mais"), encerrando as **Sessões** do **Usuário** naquela **Empresa** (RN-10, RN-08). Recomendação era revogar e criar outro **Vínculo** |
| D16 | Tempo de resposta | Mínimo de 200 ms em login, cadastro e pedido de redefinição, ideia do Gustavo (RN-05) |
| D20 | "Quem fez" | Chave estrangeira para o cadastro do **Usuário** no banco da **Empresa** (RN-17); o nome vem de lá |
| D21 | O **Admin** dentro de uma **Empresa** | Escolhe a **Empresa** no login e ganha um cadastro automático no banco dela na primeira vez (RN-16). Recusada: guardar o id do **Admin** sem chave estrangeira |
| D22 | "Esqueci minha senha" | Por e-mail, com as regras do OWASP (RN-12); Mailpit no `dev`, SMTP configurável em produção. Recomendação era, sem envio de e-mail, o **Gestor** gerar uma senha nova |
| D24 | Limite de pedidos de redefinição | 3 por e-mail por hora, excesso descartado em silêncio (RN-12) |
| D25 | Trocar a senha encerra as outras **Sessões**? | Sim, menos a atual (RN-08) |
| D26 | O front diante de `401` e `403` | `401` leva ao login; `403` mostra a mensagem e mantém o **Usuário** logado. Registro para o ciclo do front |
| D27 | O termo para o período logado | **Sessão**, no glossário, distinta da **Estadia** |
| D28 | Ordem das gravações nos dois bancos (revisão, A1) | Cadastrar grava primeiro na **Empresa**; revogar e mudar **Perfil** encerram as **Sessões** primeiro; o cadastro na **Empresa** nunca é apagado (RN-19, ADR 0013) |
| D29 | Login com a senha certa numa **Empresa** suspensa (revisão, A2) | `403 TENANT_SUSPENDED` (ou `503`), só para quem acertou a senha; a lista do **Consultor** mostra só **Empresas** `ACTIVE` (RN-03, RN-06) |
| D30 | O que a contagem do bloqueio guarda (revisão, A3) | O hash do e-mail, apagado depois dos 15 minutos (RN-04) |
| D31 | O token do link na URL (revisão, A4) | `Referrer-Policy: no-referrer` na página do front; troca numa única chamada; uso único e 30 minutos (RN-12) |
| D32 | O cadastro do **Admin** na lista do **Gestor** (revisão, A5) | Aparece, marcado como "Admin da plataforma", sem poder ser revogado pelo **Gestor** (RN-16) |
| D33 | Como o **Consultor** escolhe a **Empresa** (P1) | Depois de validar e-mail e senha, a API mostra as **Empresas**; com uma só, entra direto. Um tíquete de 2 minutos e uso único liga os dois passos (RN-06) |
| D34 | Validade e reenvio do **Convite** (P3, P4) | 24 horas (proposta era 72); o **Gestor** pode reenviar, e o anterior deixa de valer (RN-12) |
| D35 | Novo login no mesmo navegador (P5) | Encerra a **Sessão** anterior (RN-06) |

### D8: Quem emite o token, e como a revogação imediata funciona?
A pergunta foi **qual software faz o login e assina o token**, e a resposta da D4 (revogação na hora) mudou a comparação: com ela, toda requisição consulta o banco, qualquer que seja a opção.

| Opção | Prós | Contras |
|---|---|---|
| A) **Sessão** no servidor, sem JWT (Spring Session JDBC, cookie com um id aleatório) | Menor código nosso; revogação nativa; o padrão mais seguro do RFC 10017 (o token nunca chega ao JavaScript) | Tira o JWT do PDI, que o `CLAUDE.md` lista como objetivo |
| B) **JWT + Sessão no banco, sem refresh token** | Mantém o JWT; revogação na hora; pouco código (login, a tabela de **Sessões** e um validador a mais); reaproveita o padrão "consulta por requisição" do status da **Empresa** | "Um id de sessão vestido de JWT": a consulta acontece do mesmo jeito. O front precisa guardar o token (D11) |
| C) JWT curto + refresh token com rotação + **Sessão** no banco | A arquitetura dos tutoriais, cobrada em entrevistas | O maior código de autenticação (rotação, detecção de reuso, duas abas renovando juntas); com revogação na hora, o refresh quase não acrescenta segurança |
| (D) Spring Authorization Server ou Keycloak | Padrão OAuth; o Keycloak traz tela de login, bloqueio e MFA | Mais um servidor; aprende-se a configurar a ferramenta, não o mecanismo; o OAuth 2.1 não tem login direto com usuário e senha |

- **Recomendação:** A e B próximas (A, se o JWT não fosse obrigatório no PDI; B, se fosse). C só faria sentido se o objetivo fosse treinar autenticação.
- **Escolha do Gustavo:** B. "Assim conseguimos trabalhar bem o encerramento da **Sessão**."
- **Melhoria futura:** **Sessões** no Redis, com expiração automática por chave (TTL). Se o Redis entrar como cache na frente do Postgres, revogar tem de apagar a chave também, senão a brecha da D4 volta.

### D9: Algoritmo de assinatura
| Opção | Prós | Contras |
|---|---|---|
| A) HS256 (uma chave secreta) | OWASP: HMAC com SHA-2 "Recommended"; simples, porque quem emite e quem valida é a mesma API | Quem valida também consegue emitir: não serve se outro serviço precisar validar |
| B) ES384 (par de chaves) | Outros serviços validam sem poder emitir; o preferido do OWASP entre os de chave pública (RS256 "Not recommended"; ES256 a aposentar) | Gestão e rotação de par de chaves, sem uso real aqui |

- **Escolha do Gustavo:** A, com chave aleatória de 256 bits vinda de variável de ambiente. Atenção na implementação: o Resource Server do Spring aceita só RS256 por padrão; o HS256 precisa ser configurado, e nenhum outro algoritmo pode ser aceito (RFC 8725).

### D10: Hash de senha
| Opção | Prós | Contras |
|---|---|---|
| A) Argon2id | A primeira opção do OWASP (mínimo 19 MiB, 2 iterações) | Exige o BouncyCastle (ou a alternativa com Password4j do Spring Security 7); ~19 MiB por login |
| B) bcrypt | Padrão do Spring, sem dependência | OWASP: "só em sistemas legados"; corta senhas acima de 72 bytes |

- **Escolha do Gustavo:** A, pelo `DelegatingPasswordEncoder`.

### D11: Como o JWT viaja entre o front e a API
| Opção | Prós | Contras |
|---|---|---|
| A) Header `Authorization: Bearer` | Padrão do Spring; simples de testar | O JavaScript guarda o token: um XSS o rouba. Em memória, perde-se no F5; no `sessionStorage`, o XSS lê |
| B) Cookie `HttpOnly` | O token nunca chega ao JavaScript; continua logado no F5; o RFC 10017 põe os padrões sem token no JavaScript como os mais seguros | Exige proteção contra CSRF e um `BearerTokenResolver` que leia o cookie |

- **Escolha do Gustavo:** B, com `SameSite=Strict` e o `csrf.spa()` do Spring Security.

### D13: Proteção contra força bruta
| Opção | Prós | Contras |
|---|---|---|
| A) Bloqueio fixo: 5 erros → 15 minutos | Simples de explicar e testar | Permite trancar o **Gestor** de propósito (DoS dirigido) |
| B) Atraso exponencial (1 s, 2 s, 4 s...) | O exemplo do OWASP; atrapalha menos o legítimo | Mais lógica, mais difícil de testar |
| C) Fora do ciclo | Menos escopo | Login sem proteção |

- **Escolha do Gustavo:** A, com o contador **pelo texto do e-mail**, exista ele ou não ("vai bater na API do mesmo jeito"), e a mensagem sempre genérica (RN-03, RN-04). O risco de DoS fica registrado (seção 8).

### D15: Cadastro com um e-mail já usado
| Opção | Prós | Contras |
|---|---|---|
| A) `409 EMAIL_IN_USE` | O **Gestor** entende o problema; segue a convenção do projeto (T4.3: violação esperada vira `409`); o vazamento fica restrito a **Gestores** autenticados, com log (como Slack, GitHub e Google Workspace nos convites) | Revela que o e-mail existe na plataforma |
| B) `202 Accepted` genérico, sem criar | Não revela nada | O **Gestor** fica sem saber o que aconteceu |
| C) `500` | (escolha do Gustavo) | `201` para e-mail novo e `500` para e-mail usado ainda revelam a diferença; o `500` significa "bug" e gera log de `ERROR` com *stack trace* |

- **Recomendação:** A.
- **Escolha do Gustavo:** C, com o tempo mínimo de resposta (RN-05), confirmada na revisão. O `500` vale para e-mail com **Vínculo** ativo incompatível e para quem já teve **Vínculo** (o recadastro é melhoria futura); a sobra de um cadastro que falhou no meio é reaproveitada, sem `500` (RN-11).
- **Consequência para a implementação:** no resto da API, `500` é bug e gera log de `ERROR` com *stack trace*. Este caso precisa de um tratamento próprio, que responde `500` sem registrar como bug, para não disparar alertas falsos (ADR 0015).

### D17: Regras de senha
| Opção | Prós | Contras |
|---|---|---|
| A) NIST SP 800-63B-4: 15 a 64 caracteres, sem regra de composição, lista de senhas comuns | A referência atual (2025); o NIST proíbe (*SHALL NOT*) exigir composição, porque ela gera `Senha@123` | 15 caracteres incomodam no começo |
| B) Mínimo de 8, com composição | O padrão antigo, ainda comum | Senhas curtas e previsíveis |

- **Escolha do Gustavo:** A **mais** a composição (uma maiúscula, um número e um caractere especial): "isso é indispensável" (RN-13). Desvio consciente do NIST, registrado.

### D18: O que o **Admin** pode fazer
| Opção | Prós | Contras |
|---|---|---|
| A) Só a plataforma, sem dados operacionais (análise 001) | Menor privilégio: uma conta de **Admin** comprometida não lê placas nem **Estadias** de ninguém; alinhado à LGPD (dados de clientes só com consentimento) | O suporte precisa de outro caminho para olhar uma **Empresa** |
| B) Tudo, em qualquer **Empresa** | O **Admin** é "um cara de projetos": resolve qualquer coisa; é o que o contrato prevê ("querendo ou não, vou ter acesso aos dados") | Uma conta de **Admin** comprometida expõe todas as **Empresas** (o vazamento da conta é mais comum que o do servidor) |

- **Recomendação:** A, ou o meio-termo de entrar em qualquer **Empresa** com toda ação registrada como **Admin**.
- **Escolha do Gustavo:** B, com MFA como melhoria futura. Reverte a regra da análise 001; as ações do **Admin** aparecem como dele (RN-16).

### D19: Onde mora cada coisa
| Autenticador (só autentica) | Banco da **Empresa** (o cadastro dela) |
|---|---|
| **Usuário**: e-mail, hash da senha, bloqueio, tokens de **Convite** e redefinição | O **Vínculo** em detalhe: nome, **Perfil**, **Unidades** atribuídas |
| **Vínculo**, só a existência ("o **Usuário** X pode entrar na **Empresa** Y"), para o login listar as **Empresas** sem abrir todos os bancos | |
| **Sessão** | |

- **Proposta do Gustavo:** "o autenticador cuida da autenticação; o perfil do usuário vai ser por tenant". Reverte a regra da análise 001 (o autenticador guardaria o **Vínculo** com o **Perfil**).
- **Consequências:**
  - O "quem fez" ganha chave estrangeira de verdade, no mesmo banco da **Estadia** (D20).
  - O login lê o **Perfil** e o nome no banco da **Empresa** escolhida, com o usuário de banco dela, e os coloca no JWT.
  - Mudar o **Perfil** ou revogar um **Vínculo** toca os dois bancos, sem transação entre eles: a ordem é **encerrar as Sessões primeiro** e mudar o banco da **Empresa** depois (a ordem "segura na falha", seção 6).
  - O **Consultor** tem um cadastro em cada **Empresa** em que atua.

### D23: A primeira senha
| Opção | Prós | Contras |
|---|---|---|
| A) Senha provisória única, gerada pela API e mostrada uma vez a quem cadastra, com troca obrigatória no primeiro login | Não depende de e-mail | Quem cadastra sabe a senha até a troca; dois mecanismos (provisória e redefinição) |
| B) **Convite** por e-mail: um link para o próprio **Usuário** definir a senha | Ninguém nunca sabe a senha de outro; um mecanismo só (o mesmo link da redefinição); sem troca obrigatória | Todo **Usuário** precisa de um e-mail que ele acesse |

- **Escolha do Gustavo:** B. Substitui a ideia inicial de uma "senha padrão" com troca obrigatória, que permitiria a um colega entrar antes do novo **Usuário** e tomar a conta.

## 8. Riscos

| Risco | Impacto | Mitigação |
|---|---|---|
| Uma conta de **Admin** comprometida (phishing, senha reaproveitada) | Crítico: dados de todas as **Empresas** (D18) | Senhas fortes (RN-13), bloqueio (RN-04), ações do **Admin** registradas (RN-16); MFA como melhoria futura |
| A chave HS256 vaza | Crítico: qualquer um emite tokens de qualquer **Empresa** | Chave de 256 bits só em variável de ambiente, nunca no repositório; a **Sessão** no banco limita o estrago (um token forjado precisa de um `sid` ativo); trocar a chave encerra todas as **Sessões** |
| O validador aceita outro algoritmo (`none`, ou RS256 com a chave HS256 como "pública") | Crítico: tokens falsificados | Só HS256 aceito, configurado explicitamente; teste com token `none` e com algoritmo trocado |
| Bloqueio usado para trancar o **Gestor** de propósito | Médio: o **Gestor** fica 15 min sem entrar | Risco aceito (D13); "esqueci minha senha" continua funcionando |
| Diferença de tempo revela o e-mail | Médio: enumeração | Hash falso do Spring e tempo mínimo de 200 ms (RN-05), folgado acima do tempo normal; teste que compara tempos |
| `201` × `500` no cadastro revela o e-mail | Baixo: só **Gestores** autenticados veem | Decisão do Gustavo (D15), confirmada na revisão |
| Um cadastro falha entre os dois bancos | Médio: o e-mail ficaria preso no `500` | Ordem "segura na falha" e reaproveitamento da sobra (RN-19, RN-11); teste com falha simulada entre os passos |
| Um **Usuário** desligado não pode ser recadastrado | Médio: o **Gestor** não consegue recontratar | Limitação aceita neste ciclo; melhoria futura (seção 4) |
| A contagem do bloqueio cresce com e-mails inventados | Médio: tabela sem limite, com dados de quem nem é **Usuário** | Hash do e-mail e linha apagada depois de 15 minutos (RN-04) |
| O `TenantFilter` roda antes da autenticação, ou volta a ler um header | Crítico: **Empresa** errada ou forjável | Ordem dos filtros fixada no plano; teste de isolamento com o header antigo enviado de propósito |
| CSRF com o cookie de sessão | Alto: ações em nome da vítima | `SameSite=Strict` e `csrf.spa()` (D11) |
| Mudar o **Perfil** falha no meio (dois bancos) | Baixo | Ordem "segura na falha" (D19) |
| O **Convite** cai na caixa de spam ou o **Operador** não tem e-mail | Médio: o **Operador** não consegue entrar | Mailpit no `dev`; em produção, o remetente precisa de SPF e DKIM; reenvio do **Convite** pelo **Gestor** (D34) |
| *Host header injection* no link do e-mail | Alto: roubo do token de redefinição | Endereço do link vindo da configuração (RN-12) |
| A consulta da **Sessão** a cada requisição pesa | Baixo hoje | Busca pela chave primária; junção com a consulta do status da **Empresa**; Redis como melhoria (D8) |
| Um log grava senha, token ou e-mail | Alto: vazamento | Regra de logs (seção 5) e um teste que procura esses valores no log |

## 9. Perguntas em aberto

- Nenhuma. As cinco do rascunho foram fechadas na revisão de 2026-12-14: P1 (D33), P2 (D15), P3 e P4 (D34), P5 (D35).

## 10. Referências

- [OWASP: JSON Web Token Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/JSON_Web_Token_Cheat_Sheet.html)
- [OWASP: Authentication Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Authentication_Cheat_Sheet.html)
- [OWASP: Password Storage Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html)
- [OWASP: Session Management Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html)
- [OWASP: Forgot Password Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Forgot_Password_Cheat_Sheet.html)
- [OWASP: Authorization Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Cheat_Sheet.html)
- [OWASP: Authorization Testing Automation Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Authorization_Testing_Automation_Cheat_Sheet.html)
- [RFC 8725: JSON Web Token Best Current Practices](https://datatracker.ietf.org/doc/html/rfc8725)
- [RFC 10017: OAuth 2.0 for Browser-Based Applications](https://datatracker.ietf.org/doc/rfc10017/)
- [NIST SP 800-63B-4: Authenticators](https://pages.nist.gov/800-63-4/sp800-63b/authenticators)
- [Spring Security 7: OAuth 2.0 Resource Server JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html)
- [Spring Security 7: Bearer Tokens](https://docs.spring.io/spring-security/servlet/oauth2/resource-server/bearer-tokens.html)
- [Spring Security 7: OAuth2 (JwtEncoder)](https://docs.spring.io/spring-security/reference/servlet/oauth2/index.html)
- [Spring Security 7: Password Storage](https://docs.spring.io/spring-security/reference/features/authentication/password-storage.html)
- [Spring Security 7: CSRF](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html)
- [Spring Security 7: OAuth 2.1 Authorization Server](https://docs.spring.io/spring-security/reference/servlet/oauth2/authorization-server/index.html)
- [Spring Boot 4.0: Spring Session](https://docs.spring.io/spring-boot/4.0/reference/web/spring-session.html)
- [Spring Boot 4.0: Sending Email](https://docs.spring.io/spring-boot/4.0/reference/io/email.html)
- [Mailpit](https://mailpit.axllent.org/)
- [WorkOS: the stateless JWT logout problem](https://workos.com/blog/stateless-jwt-logout-problem)
- [WorkOS: session management best practices](https://workos.com/blog/session-management-best-practices)
- [Netwrix: NIST password guidelines explained](https://netwrix.com/en/resources/blog/nist-password-guidelines/)

## 11. Revisão

**Data:** 2026-12-14

**Checklist:**

| Item | Resultado |
|---|---|
| Objetivo e escopo | Atenção: claros, mas o ciclo é grande (login, **Sessão**, CSRF, **Perfis**, cadastro, **Convite**, e-mail, redefinição, "quem fez"); o plano precisa de fases bem divididas |
| Regras de negócio | Problema, resolvido: faltavam a falha no meio de um cadastro em dois bancos (A1 → RN-19) e o login numa **Empresa** suspensa (A2 → RN-03) |
| Isolamento | Atenção, resolvido: o cadastro automático do **Admin** no banco da **Empresa** ficou visível e protegido (A5 → RN-16) |
| Segurança | Atenção, resolvido: a contagem do bloqueio guardava e-mails arbitrários (A3 → RN-04) e o token do link vai na URL (A4 → RN-12) |
| Logs e observabilidade | OK |
| Decisões | Atenção: D15 (`500`), D18 (**Admin** faz tudo) e D19 (onde moram os dados) contrariam a convenção do projeto, a RN-05 da análise 001 e o ADR 0001. São decisões do Gustavo, registradas em ADR com os contra-argumentos |
| Consistência | Atenção, resolvido: o ADR 0005 ficou desatualizado (sai o `PLATFORM_KEY_INVALID`, entram os `401` e `403` de autenticação) → complementado pela 0015 |
| Aprendizado | OK; acrescentado o conceito da ordem dos filtros (A7) |

**Achados e o que mudou:**
- **A1 (Problema):** cadastrar grava em dois bancos sem transação; uma falha no meio, somada ao `500` para e-mail usado, prenderia o e-mail para sempre. Também ficou claro que o cadastro na **Empresa** não pode ser apagado (o "quem fez" aponta para ele). → RN-19 e o reaproveitamento na RN-11. Na discussão apareceu o caso do **Usuário** desligado que volta a ser cadastrado; o Gustavo o deixou como melhoria futura.
- **A2 (Problema):** a RN-03 (mensagem genérica) e o ADR 0005 (`TENANT_SUSPENDED` claro) se contradiziam no login. → A situação da **Empresa** só é revelada a quem acertou a senha.
- **A3 a A5 (Atenção):** hash do e-mail no bloqueio; `Referrer-Policy` e troca numa chamada só para o token do link; **Admin** visível na lista do **Gestor**.
- **A6 a A8 (Atenção, sem decisão):** complemento do ADR 0005; a ordem dos filtros (Conceitos e riscos); o `curl` no `dev` fica mais trabalhoso (o plano entrega um script).
- **Perguntas em aberto:** P1 a P5 fechadas (D33 a D35); o **Convite** ficou com 24 horas, e não 72.

**ADRs criados:** [0011](../decisoes/0011-jwt-com-sessao-no-banco.md) (JWT + **Sessão** no banco, HS256, sem refresh), [0012](../decisoes/0012-jwt-em-cookie-httponly.md) (cookie `HttpOnly` + CSRF), [0013](../decisoes/0013-autenticador-so-autentica.md) (o autenticador só autentica; complementa a 0001), [0014](../decisoes/0014-admin-com-acesso-a-todas-as-empresas.md) (**Admin** em qualquer **Empresa**; substitui a RN-05 da análise 001), [0015](../decisoes/0015-nao-revelar-se-um-email-existe.md) (não revelar se um e-mail existe; complementa a 0005), [0016](../decisoes/0016-senhas-argon2id-e-regras.md) (Argon2id e regras de senha).

**Sem ADR** (fáceis de reverter ou sem trade-off real): D12 (4 horas), D13 (5 erros → 15 minutos), D22 a D24 (e-mail, **Convite** e limite de pedidos), D33 a D35 e as decisões de escopo da tabela.
