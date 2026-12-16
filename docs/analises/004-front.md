# Análise 004: O front da apresentação

- **Status:** aprovada
- **Data:** 2026-12-14 (revisada no mesmo dia; D13 e D14 na revisão do design, em 2026-12-15)
- **ADRs relacionados:** [0017](../decisoes/0017-front-e-api-na-mesma-origem.md), [0018](../decisoes/0018-front-em-repositorio-separado.md), [0019](../decisoes/0019-pilha-do-front.md), [0020](../decisoes/0020-admin-escolhe-a-empresa-no-login-com-busca.md). Este ciclo também usa as decisões da [0012](../decisoes/0012-jwt-em-cookie-httponly.md) (JWT em cookie `HttpOnly` e CSRF no modelo SPA) e da [0014](../decisoes/0014-admin-com-acesso-a-todas-as-empresas.md) (o Admin nas Empresas).
- **Glossário:** [GLOSSARY.md](../../GLOSSARY.md). O termo novo deste ciclo é **Equipe**.

## 1. Objetivo

O PDI é de backend, e a API já faz o ciclo inteiro: cadastro de **Empresas**, login, **Equipe**, **Unidades**, **Tabela de preços**, **Check-in** e **Checkout**. Hoje, porém, ela só aparece pelo `curl`. Este ciclo cria telas simples para **mostrar o backend funcionando na apresentação**. O que deve ficar visível para a plateia: o isolamento entre **Empresas**, as permissões por **Perfil**, as respostas de erro com `requestId` e o rastro de quem fez o quê.

O front não é um produto: é um palco para o backend. O visual dá pouco trabalho, e só entram as telas do roteiro da demonstração.

## 2. O que o Gustavo quer aprender

O foco é a integração entre o navegador e a API, não o framework de front:
- como o navegador trata os cookies `HttpOnly`, `Secure`, `SameSite` e o prefixo `__Host-`;
- o CSRF do lado da página: ler o `XSRF-TOKEN` e devolvê-lo no header;
- *same-origin* e CORS: servir o front e a API para que o navegador os veja como uma origem só;
- como o front reage a `401` e `403` (a D26 da análise 003).

O Claude escreve o front e explica só o necessário do framework.

## 3. Estado atual

**A API já entrega:**
- **Login em dois passos:** `POST /auth/login` → `POST /auth/login/tenant`, com o tíquete. Mais `POST /auth/logout` e `GET /auth/me`.
- **Senhas:** `POST /auth/password-reset`, `POST /auth/password-reset/confirm`, `PUT /auth/password`.
- **Os links dos e-mails** apontam para o front:
  - `/definir-senha#token=…` (**Convite**);
  - `/redefinir-senha#token=…` (redefinição).
  
  O endereço vem de `myparking.mail.front-url`, que no `dev` é `http://localhost:5173`, a porta do Vite.
- **Plataforma:** `/platform/tenants`, para cadastrar, listar, ver, suspender, reativar e cadastrar Gestor.
- **Empresa:**
  - `/units` e `/units/{id}/price-table`;
  - `/units/{id}/stays`, `/stays/{id}` e `/stays/{id}/checkout`;
  - `/vehicle-catalog`;
  - `/users`: a **Equipe**, com Perfil, revogação, Convite e Unidades.
- **Erros:** todo erro é um `ProblemDetail` com `code` e `requestId`.
- **Cookies:** `__Host-session` (o JWT; `HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/`) e `XSRF-TOKEN` (legível pelo JavaScript, `Secure`, `SameSite=Strict`).

**Falta:**
- o front inteiro;
- o roteiro da apresentação;
- um jeito de zerar o `dev`.

O `GET /auth/me` devolve o id, o e-mail, o Perfil, o **slug** da Empresa e o vencimento. Não traz o nome da pessoa nem o nome da Empresa (D7).

**Achado da pesquisa, conferido por teste:** as fontes sobre o cookie `__Host-` em `http://localhost` se contradizem. Uma tabela de 2023, na issue 2605 do HTTP WG, diz que o Chrome o recusa. Um relato de 2026, na issue 3477 do Lightpanda, diz que ele aceita, porque trata o *loopback* (`localhost` e `127.0.0.1`) como origem confiável. O teste no Chrome 158 desta máquina, em 2026-12-14, mostrou que ele **aceita** `Secure`, `__Secure-` e `__Host-` (com `HttpOnly` e `SameSite=Strict`) em `http://localhost` e `http://127.0.0.1`. O Safari ainda recusa qualquer cookie `Secure` ali (WebKit 232088). O Firefox não foi testado. Consequência: no Chrome e no Edge, o `dev` funciona em `http` sem mudança na API (D4).

## 4. Escopo

- **Dentro**, seguindo o roteiro da demonstração:
  - **Login:** e-mail e senha, a escolha da **Empresa** (com "Plataforma" para o **Admin**) e o logout.
  - **Senhas:** a tela "definir senha" (para o **Convite** e para a redefinição) e o "Esqueci minha senha".
  - **A visão do Admin:** a lista das **Empresas**, o cadastro de uma **Empresa**, o cadastro do **Gestor**, suspender e reativar.
  - **A visão da Empresa:** **Unidades**, **Tabela de preços** e **Equipe** completa (cadastrar, mudar o **Perfil**, revogar, reenviar o **Convite**, atribuir **Unidades**).
  - **Estadias:** as **Estadias** em aberto da **Unidade**, o **Check-in** e o **Checkout**.
  - **Erros:** a mensagem e o `requestId` em todo erro.
  - **Design das telas** no Claude Design, antes do código (D12).
  - **Testes de ponta a ponta** com o Playwright, seguindo o roteiro da demonstração (D8), e um script que apaga os dados criados por eles (D11).
  - **Para a demonstração:** o roteiro da apresentação (`docs/apresentacao.md`) e um jeito de zerar o `dev`.
- **Fora** (fica para depois):
  - trocar a senha logado;
  - reprocessar uma **Empresa** FAILED e o histórico de status;
  - histórico de **Estadias** encerradas, que a API não tem;
  - o simulador de cobrança;
  - o `Idempotency-Key` contra o duplo clique;
  - telas caprichadas para celular, tema escuro e acessibilidade além do básico;
  - o deploy de produção do front.

## 5. Requisitos

### Funcionais
- **RF-01:** Login com e-mail e senha. Se a API pedir a escolha, uma tela mostra as opções (para o **Admin**, "Plataforma" e as **Empresas** ativas), com um campo de busca (D14). O logout encerra a **Sessão**.
- **RF-02:** As telas `/definir-senha` e `/redefinir-senha` leem o token do link e definem a senha, mostrando as regras da RN-13 da análise 003. "Esqueci minha senha" pede o e-mail e mostra sempre a mesma mensagem, a da ADR 0015.
- **RF-03:** A visão do **Admin**:
  - a lista das **Empresas**, com o status, a busca por nome, slug ou CNPJ, o filtro de status e a paginação (D13);
  - cadastrar uma **Empresa**, mostrando se ficou ACTIVE ou FAILED;
  - cadastrar o **Gestor**;
  - suspender, com o motivo obrigatório, e reativar.
- **RF-04:** As **Unidades**: listar, criar e editar. A **Tabela de preços**: ver a vigente e definir uma nova versão.
- **RF-05:** A **Equipe**:
  - a lista, com as marcas "Admin da plataforma", "Convite pendente" e "desligado" e o último acesso;
  - cadastrar um **Operador** ou um **Consultor**;
  - mudar o **Perfil**;
  - revogar;
  - reenviar o **Convite**;
  - atribuir **Unidades** ao **Operador**.
- **RF-06:** As **Estadias**:
  - escolher uma **Unidade** entre as que a **Sessão** alcança;
  - ver as **Estadias** em aberto;
  - fazer o **Check-in**, com marca e modelo escolhidos nas listas do **Catálogo de veículos**;
  - fazer o **Checkout**, mostrando o valor e quem fez cada etapa.
- **RF-07:** O cabeçalho mostra quem está logado, o **Perfil** e a **Empresa** (ou "Plataforma"). O menu traz só as telas que o **Perfil** usa. Na **Sessão** da "Plataforma", o **Admin** aparece como "Admin da plataforma": o **Usuário** do autenticador não tem nome (revisão, A1).
- **RF-08:** Todo erro mostra a mensagem da API e o `requestId`.
- **RF-09:** O roteiro da apresentação em `docs/apresentacao.md`, com os passos e o que mostrar em cada um, e um jeito de zerar o `dev` antes de apresentar (D9).

### Regras de negócio
- **RN-01:** O menu e os botões seguem a matriz de permissões (RN-14 da análise 003). O **Consultor** vê as telas de leitura, sem os botões de alterar. Esconder um botão é só conforto: quem decide é a API, e uma chamada sem permissão continua recebendo `403`.
- **RN-02:** A **Empresa** das telas é sempre a da **Sessão**. O front nunca escolhe **Empresa** fora do login: nenhum header, nenhum parâmetro.
- **RN-03:** Trocar de **Empresa** é sair e entrar de novo (RN-06 da análise 003). Vale também para o **Admin** (D14, ADR 0020).
- **RN-04:** Revogar um **Vínculo** e suspender uma **Empresa** pedem confirmação. Suspender pede o motivo.
- **RN-05:** Na tela "definir senha", o front lê o token do link e o tira da barra de endereço antes de qualquer outra coisa. A página não envia o `Referer` (D31 da análise 003).
- **RN-06:** As datas e horas aparecem no fuso do navegador (a API guarda tudo em UTC). Os valores aparecem em reais, com duas casas.
- **RN-07:** Como o front reage aos erros, decidido pelo `code` do `ProblemDetail`, e não só pelo status HTTP (revisão, P3; refina a D26 da análise 003):
  - **`401` numa tela logada:** vai para o login.
  - **`403 TENANT_SUSPENDED`:** o front encerra a **Sessão** (`POST /auth/logout`, que funciona com a **Empresa** suspensa, porque o `/auth` fica fora do filtro da **Empresa**) e vai para o login com a mensagem "Esta Empresa está suspensa.". Se a pessoa tentar entrar de novo, o próprio login devolve a mesma mensagem.
  - **Outro `403`:** mostra a mensagem e o `requestId`, e o **Usuário** continua logado.
  - **Telas de entrada** (login, escolha da **Empresa**, definir senha, esqueci a senha): o erro fica na própria tela. Assim, a senha errada (`401 INVALID_CREDENTIALS`) não leva ao login de novo.
- **RN-08:** Um botão que altera dados (como **Check-in**, **Checkout** e cadastros) fica desabilitado enquanto a chamada está em andamento. É a proteção básica contra o duplo clique; o `Idempotency-Key` fica para depois (revisão, A2).
- **RN-09:** As listas têm busca (revisão do design, 2026-12-15). A busca acontece onde a lista está inteira:
  - **Empresas:** no servidor, porque a API pagina (D13). Uma busca só no front acharia só a página carregada.
  - **Escolha da Empresa no login:** no front, porque o login já devolve a lista inteira das **Empresas** ativas (D14).
  - **Unidades, Equipe e Estadias:** no front, porque a API devolve a lista inteira da **Empresa**. Ignora maiúsculas e acentos; nas **Estadias**, busca pela placa (sem o hífen) ou pelo veículo.
  - **Senha:** as telas de definir senha conferem as regras ao digitar, com expressões regulares Unicode iguais às do `PasswordPolicy` (tamanho de 15 a 64 em *code points*, `\p{Lu}`, `\p{Nd}` e o caractere especial). A regra das senhas comuns e do e-mail fica só na API, que tem a lista. O botão só habilita quando as regras do front passam. "Esqueci minha senha" confere o formato do e-mail antes de enviar.

### Não funcionais
- **Isolamento entre tenants:** o front não guarda nem envia **Empresa** nenhuma: ela vem do JWT, que o JavaScript nem consegue ler (`HttpOnly`). A demonstração prova o isolamento pelas telas:
  - a **Empresa** B não enxerga a A;
  - o **Operador** não alcança a **Unidade** alheia;
  - a **Empresa** suspensa é recusada na hora.
- **Segurança:**
  - Nenhum token no `localStorage`. O JWT fica no cookie `HttpOnly` (ADR 0012).
  - O CSRF segue o modelo *double-submit*: o front lê o `XSRF-TOKEN` e o envia no `X-XSRF-TOKEN` em toda requisição que altera dados.
  - O React escapa o texto por padrão. O `dangerouslySetInnerHTML` é proibido.
  - O token do link fica no fragmento (`#`), que o navegador não envia ao servidor, e é tirado da barra (RN-05).
  - Nada vem de fora nas telas: nenhuma fonte, script ou CSS de CDN. O HeroUI e o Tailwind vão no bundle. Isso importa mais na tela que recebe o token do link (revisão, A3).
  - Uma política de conteúdo (CSP) fica para o deploy de produção.
- **Logs e observabilidade:** o `requestId` na tela (RF-08) liga o erro que a plateia vê à linha do log da API. O front não manda logs próprios.
- **Desempenho:** as listas de uma **Empresa** são pequenas. A de **Empresas** pode ter milhares: ela pagina na API, e a busca por "contém" usa um índice trigram (`pg_trgm`), porque o índice comum (B-tree) não atende um `ILIKE '%termo%'` (D13).

## 6. Conceitos

**SPA (*Single-Page Application*).** O navegador baixa uma página só, com o JavaScript do app inteiro. Daí em diante, as telas trocam sem recarregar a página: o JavaScript chama a API e redesenha só o que mudou. O contrário é o site em que o servidor monta cada página (o Thymeleaf, no mundo Spring).

**Origem e site (*origin* e *site*).** A **origem** é o trio esquema + host + porta: `http://localhost:5173` e `http://localhost:8080` são origens diferentes. O **site** é mais largo: o esquema e o domínio registrável, sem a porta. Por isso essas duas origens são o **mesmo site**. O `SameSite` dos cookies olha o site. O CORS e a *same-origin policy* olham a origem.

**Same-origin policy e CORS.** Por padrão, o JavaScript de uma origem não lê a resposta de outra origem. O CORS (*Cross-Origin Resource Sharing*) é o jeito de a API dizer "esta outra origem pode", com headers como `Access-Control-Allow-Origin`. Com cookies, a API também precisa enviar `Access-Control-Allow-Credentials: true`. Cada liberação é uma porta aberta a mais, que precisa ser configurada direito.

**Proxy reverso.** Um servidor no meio do caminho que recebe as requisições do navegador e as repassa. No `dev`, o próprio Vite pode fazer isso: o navegador só fala com `localhost:5173`, e o Vite repassa o que começa com `/auth`, `/units` e companhia para a API na 8080. Para o navegador existe **uma origem só**, e o CORS deixa de ser necessário. Em produção, o mesmo papel é do Nginx ou de um *load balancer*.

**Cookies `Secure`, `HttpOnly`, `SameSite` e o prefixo `__Host-`.**
- `Secure`: o cookie só viaja em HTTPS.
- `HttpOnly`: o JavaScript não o lê. Assim, um XSS não rouba o JWT.
- `SameSite=Strict`: o cookie não vai em requisições que começam em outro site.
- O prefixo `__Host-` é uma trava extra. O navegador só aceita o cookie se ele for `Secure`, com `Path=/` e sem `Domain`. Assim, nenhum subdomínio consegue sobrescrevê-lo.

Os navegadores não concordam sobre o `http://localhost`. O Chrome atual o trata como seguro e aceita os quatro tipos de cookie (testado; seção 3). O Safari recusa até o `Secure`.

**Contexto seguro (*secure context*).** É a página servida em HTTPS, ou no `localhost`, que os navegadores tratam como quase seguro. "Quase" porque o tratamento muda de navegador para navegador. Por isso a D4 fixa o navegador da demonstração.

**CSRF do lado do front.** A API grava um valor aleatório no cookie `XSRF-TOKEN`. O front o lê (este cookie não é `HttpOnly`, de propósito) e o copia no header `X-XSRF-TOKEN`. Um site malicioso consegue fazer o navegador enviar o cookie, mas não consegue lê-lo para montar o header, porque a *same-origin policy* não deixa. Esse padrão se chama *double-submit cookie*.

**Fragmento da URL (`#`).** O que vem depois do `#` fica no navegador: ele não vai ao servidor nem aos logs de acesso. Por isso o token do **Convite** viaja ali. O `history.replaceState` troca a URL da barra sem recarregar a página, e é com ele que o front apaga o token depois de lê-lo.

**XSS (*Cross-Site Scripting*).** Acontece quando um texto vindo de fora (o nome de uma **Unidade**, por exemplo) é interpretado como código na página. O React escapa todo texto por padrão. O perigo volta se alguém usar o `dangerouslySetInnerHTML`.

**Build e bundle.** O código do front (TypeScript, componentes) é transformado em alguns arquivos `.js` e `.css` estáticos, o *bundle*. O Vite faz isso no `npm run build`. No `dev`, ele serve o código direto e recarrega a tela a cada mudança.

**Biblioteca de componentes e Tailwind.** O HeroUI entrega componentes prontos (botão, tabela, modal, formulário) com visual e acessibilidade resolvidos. Desde a v3, o visual fica num pacote só de CSS (`@heroui/styles`, com classes no padrão BEM), e o comportamento fica no `@heroui/react`, construído sobre o React Aria. O Tailwind é CSS por *classes utilitárias*: em vez de escrever `.card { padding: 16px }`, coloca-se `class="p-4"` direto no elemento. Ele serve para o layout em volta dos componentes.

**Interceptors do axios.** São funções que rodam em toda requisição ou resposta, antes de o código da tela recebê-la. É ali que fica, num lugar só, a regra da RN-07: ler o `code` do erro e decidir entre login, mensagem ou nada.

**Teste de ponta a ponta (*end-to-end*, E2E).** É um teste que abre um navegador de verdade e usa o sistema como uma pessoa usaria: digita, clica, lê a tela. Ele passa pelo front, pela API, pelos bancos e pelo Mailpit. É o teste mais próximo do real e o mais lento. Por isso cobre o roteiro, enquanto as regras ficam nos testes da API.

**Ataque à cadeia de suprimentos (*supply chain attack*).** Em vez de atacar o sistema, o atacante ataca uma dependência dele. No caso do axios (D6), uma conta de mantenedor foi invadida, e uma versão maliciosa foi publicada no npm. Quem rodou `npm install` com uma faixa como `^1.14.0` recebeu o trojan sem mudar uma linha de código. Versões exatas (D10) fazem a atualização passar por uma decisão.

**TypeScript.** É JavaScript com tipos, conferidos antes de rodar. Aqui, os tipos descrevem as respostas da API, por exemplo `StayResponse` com `checkInBy: string | null`. Se um campo mudar na API, a compilação do front aponta onde quebrou.

## 7. Decisões

As dependências entre elas:
- A **D4** (o cookie no navegador) depende da **D3** (como o navegador chega à API).
- A **D6** (o módulo de chamadas) depende da **D1** (o framework).

### D1: Com o que o front é feito
| Opção | Prós | Contras |
|---|---|---|
| A) **React + TypeScript + Vite** | É o mais pedido no mercado; o react.dev indica o Vite para quem monta um app sem framework de servidor; os tipos descrevem a API | Mais conceitos do React (componentes, estado, efeitos) |
| B) Vue + TypeScript + Vite | É mais simples de ler; tem boa documentação em português | É menos pedido que o React |
| C) HTML + JavaScript, sem framework | Nada para aprender além do navegador | Com umas 12 telas, formulários e rotas, vira código repetido e frágil |

- **Recomendação:** A. É o padrão do mercado, e o Claude escreve o código. O Gustavo precisa entender só a integração com a API (seção 2).
- **Escolha do Gustavo:** A, com o HeroUI como biblioteca de componentes, o axios para as requisições (D6) e o React Router 7 para as rotas, no modo declarativo, sem o modo framework. Na T3.1, o Gustavo trocou pelo React Router 8, a versão principal atual (ADR 0019).
- **Justificativa:** o padrão do mercado, com componentes prontos para gastar pouco tempo no visual.

### D2: Onde o código do front mora
| Opção | Prós | Contras |
|---|---|---|
| A) **Pasta `frontend/` neste repositório** | Um PR por ciclo, com a API e as telas juntas; a apresentação clona um repositório só | Mistura Maven e npm no mesmo repositório |
| B) Repositório separado | Cada lado com o seu ciclo de vida | Dois repositórios para manter em sincronia, num projeto de uma pessoa |

- **Recomendação:** A. O projeto é um só, e a análise, o plano e os PRs seguem juntos.
- **Escolha do Gustavo:** B, um repositório separado para o front.
- **Consequência:** o front fica em `myparking-web`, numa pasta ao lado desta (`Downloads/myparking-web`). A análise, o plano e as mudanças na API deste ciclo (D7, D9) continuam neste repositório, e o README do front aponta para cá. O repositório no GitHub é criado pelo Gustavo quando o código for subir. O repositório do front leva só o código das telas e os testes do Playwright. O README do front explica como subir a API, os bancos e o Mailpit deste repositório, dos quais o front e os testes dependem (revisão, A4).

### D3: Como o navegador chega à API
| Opção | Prós | Contras |
|---|---|---|
| A) **Proxy do Vite: uma origem só** | Sem CORS; o cookie e o CSRF funcionam como em produção atrás de um proxy reverso; nada muda na API | Em produção, o mesmo papel precisa de um Nginx ou de um *load balancer* (fora deste ciclo) |
| B) Origens separadas, com CORS | Ensina o CORS na prática | Abre a API para outra origem com credenciais, uma porta a mais para configurar direito; o `SameSite=Strict` ainda passa (mesmo site), mas o desenho fica mais frágil |
| C) O front empacotado no jar do Spring Boot | Uma origem só, também em produção; um único processo | O build do Maven passa a precisar do Node; cada mudança no front exige empacotar de novo; a API precisa devolver o `index.html` nas rotas do front |

- **Recomendação:** A. É o caminho mais curto até "uma origem só", que é o modelo da ADR 0012, sem mexer na API. A apresentação roda no `dev`. Como servir o front em produção fica registrado para o ciclo de deploy.
- **Escolha do Gustavo:** A, o proxy do Vite, confirmada depois da comparação abaixo. Servir o front em produção fica para um ciclo de deploy, com um Nginx no papel do proxy.
- **Justificativa:** o que se decide é se o navegador vê **uma origem** ou **duas**; o proxy é só o jeito de ter uma origem no `dev`. Com duas origens em produção (`app.myparking.com` e `api.myparking.com`), o JavaScript do `app.` não lê o cookie `XSRF-TOKEN` gravado pelo `api.`, e todo POST levaria 403. No `dev` isso passaria despercebido, porque os cookies ignoram a porta. O RFC 10017 (apps de navegador) trata o front e a API num domínio comum como o cenário que dispensa o OAuth (o padrão BFF). Com o repositório separado (D2), a opção C exigiria que o build da API buscasse o do front.

### D4: O cookie `__Host-` no navegador, no `dev` (depende da D3)
O teste da seção 3 mostrou que o Chrome atual aceita o `__Host-session` em `http://localhost`. O Safari não aceita.

| Opção | Prós | Contras |
|---|---|---|
| A) **`http://localhost`, com o Chrome (ou o Edge) na demonstração e nos testes** | Nada a instalar; a API e o cookie não mudam; o Playwright usa o Chromium | Depende de um comportamento que os navegadores ainda discutem (issue 2605); o Safari não funciona |
| B) HTTPS no `dev` com o mkcert | O `dev` fica igual à produção em qualquer navegador | Instala uma autoridade certificadora local; mais um passo para quem clona o projeto, sem necessidade hoje |
| C) Um cookie sem o prefixo, só no `dev` | Funciona até no Safari | O `dev` fica diferente da produção num ponto de segurança |

- **Recomendação:** A. Ela funciona hoje, como mostrou o teste. O roteiro diz qual navegador usar, e o mkcert (B) fica como plano B, caso um Chrome futuro mude o comportamento.
- **Escolha do Gustavo:** A, o `http://localhost` com o Chrome (ou o Edge) na demonstração e o Chromium no Playwright; o mkcert fica como plano B.

### D5: A aparência
| Opção | Prós | Contras |
|---|---|---|
| A) **Pico.css** (estilo sem classes) | O HTML simples já sai apresentável; quase nenhum CSS próprio | Pouca personalização |
| B) Uma biblioteca de componentes (MUI) | Telas com cara de produto | Muito para aprender e configurar, contra o "esforço baixo" |
| C) CSS próprio | Controle total | Tempo gasto no que a plateia não avalia |

- **Recomendação:** A. Esforço baixo, com resultado limpo.
- **Escolha do Gustavo:** o HeroUI (uma biblioteca de componentes, como a opção B), com o Tailwind CSS.
- **Justificativa:** componentes prontos e o Tailwind para os ajustes de layout. O HeroUI v3 exige o React 19 e o Tailwind v4, e não funciona com o Tailwind v3.

### D6: Como o front chama a API (depende da D1)
| Opção | Prós | Contras |
|---|---|---|
| A) **Um módulo próprio sobre o `fetch`** (`api.ts`) | Cerca de 50 linhas que mostram tudo o que importa: o `X-XSRF-TOKEN`, o `ProblemDetail`, o `401` levando ao login e o `403` mostrando a mensagem; é o melhor material para a seção 2 | É código nosso |
| B) axios | Já lê o `XSRF-TOKEN` e manda o header sozinho, com os mesmos nomes do Spring | Esconde justamente o CSRF que se quer entender; uma dependência a mais |
| C) TanStack Query sobre o `fetch` | Cache, recarga e estados de carregamento prontos | Exagero para poucas telas; muitos conceitos novos |

- **Recomendação:** A. O CSRF e os erros ficam num lugar só e visíveis, o que é o objetivo de aprendizado.
- **Escolha do Gustavo:** B, o axios.
- **Consequência para o aprendizado:** desde a versão 1.6.0 (a correção do CVE-2023-45857), o axios lê o `XSRF-TOKEN` e manda o `X-XSRF-TOKEN` sozinho, só para a mesma origem: os mesmos nomes do Spring. Para o CSRF não ficar escondido, o módulo `api.ts` declara essa configuração por escrito, e os *interceptors* do axios tratam o `ProblemDetail`, o `401` e o `403` num lugar só.
- **Atenção (cadeia de suprimentos):** em março de 2026, uma conta de mantenedor do axios foi invadida e duas versões maliciosas (1.14.1 e 0.30.4) ficaram cerca de três horas no npm, instalando um trojan de acesso remoto. Daí a D10.

### D7: O nome da pessoa e o da Empresa no cabeçalho
| Opção | Prós | Contras |
|---|---|---|
| A) **O `/auth/me` ganha `name` e `tenantName`** | "Olá, Gina, Estacionamento Demo A", e o Admin aparece como "Admin da plataforma", o que ajuda a demo da ADR 0014 | Uma mudança pequena no backend: o nome vem do cadastro na **Empresa** e o nome da **Empresa** vem do autenticador, numa consulta por chamada |
| B) O cabeçalho mostra o e-mail e o slug | Nada muda na API | "demo-a" e um e-mail são menos claros na apresentação |

- **Recomendação:** A. A mudança é pequena e deixa a demonstração legível. Fica de fora do JWT, como decidido na T4.1: o nome é lido no banco.
- **Escolha do Gustavo:** A.

### D8: Testes do front
| Opção | Prós | Contras |
|---|---|---|
| A) **Sem testes automatizados no front**; o `build` confere os tipos, e o roteiro da demo é o teste manual | Esforço baixo; as regras já estão testadas na API (a matriz, o isolamento) | Uma regressão no front só aparece rodando o roteiro |
| B) Vitest só no `api.ts` | Prova o CSRF e o tratamento de `401` e `403` | Mais uma ferramenta, para pouco código |
| C) Playwright (de ponta a ponta) | Roda o roteiro sozinho | Fora do escopo (Q4) |

- **Recomendação:** A. O PDI é de backend, e quem garante as regras é a API.
- **Escolha do Gustavo:** C, o Playwright. Isso muda o escopo da primeira rodada: os testes de ponta a ponta entram.
- **Observação honesta:** o Playwright dá mais trabalho que a opção A, porque precisa da API, dos bancos e do Mailpit rodando. O ganho é o roteiro da apresentação rodar sozinho antes de apresentar. Os detalhes estão na D11.

### D9: Como zerar o `dev` antes de apresentar
| Opção | Prós | Contras |
|---|---|---|
| A) **Um script que apaga os volumes do Docker e sobe de novo** (`docker compose down -v`) | Nenhum código novo na API; na subida, a API cria o Admin, a demo-a e a demo-b e manda os Convites dos Gestores, que viram um passo da demo | Apaga tudo, inclusive o que se queira guardar |
| B) Um endpoint só do `dev` para zerar | Não mexe no Docker | Código de risco na API, que não pode existir fora do `dev` |

- **Recomendação:** A. Uma linha de Docker, sem tocar na API. O Convite do Gestor no Mailpit já faz parte do roteiro.
- **Escolha do Gustavo:** A, o script.

### D10: As dependências do npm (cadeia de suprimentos)
O ataque ao axios em março de 2026 (D6) mostrou o risco: uma faixa como `^1.14.0` deixa o `npm install` puxar sozinho uma versão nova, inclusive uma maliciosa.

| Opção | Prós | Contras |
|---|---|---|
| A) **Versões exatas no `package.json`** (`save-exact`) | Atualizar vira uma decisão consciente | As correções de segurança também precisam ser atualizadas à mão |
| B) A, mais `npm ci` e `npm audit` no processo | Instala exatamente o que está no lock e avisa das vulnerabilidades conhecidas | Mais passos no fluxo |

- **Escolha do Gustavo:** A, as versões exatas.

### D11: Como os testes do Playwright rodam
- **Escolha do Gustavo:** como recomendado:
  - os testes rodam contra o `dev` de verdade: a API, os bancos e o Mailpit;
  - cada execução cria os próprios dados: uma **Empresa** com um nome único, o **Gestor** e o **Operador** dela. Assim, não é preciso zerar o `dev`, e nenhum teste define a senha de um **Usuário** que ele não criou;
  - o link do **Convite** é lido pela API do Mailpit;
  - o e-mail e a senha do **Admin** vêm de variáveis de ambiente, nunca do repositório;
  - um arquivo de teste por bloco do roteiro: Plataforma, Equipe, Estadias e as provas de isolamento e permissão.
- **Ajuste da revisão (P1):** cada **Empresa** criada é um banco novo no `postgres-tenants` e uma linha a mais na lista do **Admin**, que aparece na demo. O que ficou combinado:
  - **Uma Empresa por execução:** só o teste de cadastro cria uma **Empresa**, com o **Gestor** e o **Operador** dela. É o "projeto de setup" do Playwright, do qual os outros arquivos de teste dependem.
  - **A marca de teste:** o slug começa com `e2e-`, e os e-mails terminam em `@e2e.test`. O `.test` é um domínio reservado para testes (RFC 6761).
  - **Limpeza:** um script neste repositório (`docs/scripts/`) apaga o que tem a marca: o banco `parking_e2e_*`, o login `parking_e2e_*_user` e as linhas no autenticador. A API não tem "excluir Empresa", então o script faz isso direto no Postgres do `dev`. O `npm run e2e` do front o chama no fim.
  - **A trava:** o script recusa qualquer coisa sem a marca. A demo-a e a demo-b nunca são apagadas por ele.
- **Justificativa:** os testes ficam independentes do estado do `dev`, e a tela de **Empresas** da demo continua limpa.

### D12: Onde nascem os designs (revisão, P2)
| Opção | Prós | Contras |
|---|---|---|
| A) **Claude Design** (um artefato de design no Claude) | O Claude monta, e o Gustavo ajusta por comentário, sem sair daqui; o HeroUI v3 tem um pacote só de CSS (`@heroui/styles`) que funciona em HTML puro, então o design usa o mesmo visual do código | É HTML com as classes do HeroUI, sem o comportamento do React: modais e menus aparecem desenhados abertos |
| B) Sem design separado | Nada a mais | As telas são decididas no código, tela por tela, e o Gustavo só as vê prontas |
| C) Figma | O padrão do mercado | O Gustavo desenharia sozinho, fora do fluxo |

- **Recomendação:** A.
- **Escolha do Gustavo:** A, em **alta fidelidade**: "é como se fosse nosso Figma, tem que ser fiel ao que vamos codar".
  - O design usa o CSS real do HeroUI, na mesma versão exata do `package.json` (ADR 0019).
  - Mostra todas as telas e os estados da demo: a lista vazia, o erro com o `requestId`, o `403` do **Operador**, a **Empresa** suspensa e a confirmação de revogar.
  - Usa os textos de verdade.
  - É a primeira tarefa do plano. O código começa depois da aprovação do Gustavo e segue o design. Se algo mudar na implementação, o design é atualizado junto.
- **Justificativa:** o Gustavo vê as telas antes do código. O design serve a ele, e não à apresentação, em que ele mostra as telas de verdade.
- **Observação:** o Claude Design avulso (claude.ai/design) fechou em 2026-12-14 e passou a existir dentro do Claude, como um tipo de artefato. É esse que se usa.

### D13: A busca na lista de Empresas (revisão do design)
| Opção | Prós | Contras |
|---|---|---|
| A) **No servidor:** `GET /platform/tenants?q=` procura no nome, no slug e no CNPJ, junto com o filtro de status e a paginação que já existem | Acha qualquer **Empresa**, em qualquer página; o banco usa um índice | Uma migração (o índice trigram) e mais um parâmetro na API |
| B) **No front:** filtra a página carregada | Nada na API | Não acha uma **Empresa** que esteja em outra página |

- **Recomendação:** A.
- **Escolha do Gustavo:** A. Ele apontou que vão existir milhares de **Empresas**.
- **Cuidados:** o `q` vai como parâmetro da consulta, nunca concatenado no SQL (*SQL injection*); tem no máximo 100 caracteres; o `%` e o `_` digitados viram texto literal, senão um `%` traria todas. O CNPJ é buscado sem a pontuação (pontos, barra e hífen), porque ele pode ser alfanumérico; só entra na busca se o termo tiver um número (T1.4).

### D14: Como o Admin escolhe a Empresa entre milhares (revisão do design)
| Opção | Prós | Contras |
|---|---|---|
| A) **Botão "Entrar" na lista da Plataforma, sem senha** (a **Sessão** nova herda o prazo) | O mais rápido | Quem tem o cookie troca de **Empresa** à vontade |
| B) **O mesmo botão, com a senha** | Cada troca é uma autenticação de verdade | Uma rota nova de troca de **Sessão**, só para o **Admin** |
| C) **A escolha do login, com busca no servidor** | Escala para qualquer número de **Empresas** | Uma rota acessível só com o tíquete, antes da **Sessão** |
| D) **A escolha do login, com busca no front** sobre a lista que o login já devolve | Nenhuma mudança na API; um caminho de entrada só | A resposta do login cresce com o número de **Empresas** |

- **Recomendação:** primeiro A, com seis mitigações; depois, quando o Gustavo voltou para a escolha do login, D.
- **Escolha do Gustavo:** passou por B ("melhor trocar e pedir a senha") e fechou em **D**, ao ver o design: "pra entrar na empresa não vai ter esse botão, melhor botar só no login inicial, fica mais fácil pro Admin".
- **Detalhes:** [ADR 0020](../decisoes/0020-admin-escolhe-a-empresa-no-login-com-busca.md). Trocar de **Empresa** continua sendo sair e entrar (RN-03).

## 8. Riscos
| Risco | Impacto | Mitigação |
|---|---|---|
| Um Chrome futuro passar a recusar o `__Host-` em `http://localhost` | Alto: o login para de funcionar no `dev` | O Playwright pega no primeiro login; o plano B é o mkcert (D4, opção B) |
| A demo ao vivo falha (Docker, provisionamento lento) | Alto: a apresentação trava | Zerar e ensaiar antes (D9); o roteiro tem um plano B pelo `curl` (`docs/scripts/login.sh`) |
| Achar que esconder um botão protege algo | Médio: uma falsa sensação de segurança | A RN-01 diz que quem decide é a API; a demo mostra uma chamada sem permissão recebendo `403` |
| Apresentar com o Safari | Alto: o login não funciona | O roteiro pede o Chrome ou o Edge (D4) |
| O script de limpeza apagar uma Empresa de verdade | Alto: perde os dados dela | Ele só aceita slugs `e2e-*` e e-mails `@e2e.test` (D11); roda só no `dev` |
| A resposta do login do **Admin** crescer com o número de **Empresas** | Médio: com dezenas de milhares, a escolha fica lenta | Com 5.000, são uns 60 KB com gzip; acima de dezenas de milhares, migrar para a busca no servidor (D14, opção C) |
| O código sair diferente do design | Médio: o design perde o valor de referência | O design usa o mesmo CSS do código (`@heroui/styles`, na mesma versão) (D12) |
| A API e os tipos do front saírem de sincronia | Baixo | O TypeScript aponta os campos que mudaram; os DTOs da API são poucos |

## 9. Perguntas em aberto
- Nenhuma: as decisões D1 a D14 foram tomadas e revisadas.

## 10. Referências
- [React: Build a React app from Scratch (Vite)](https://react.dev/learn/build-a-react-app-from-scratch)
- [React: Creating a React App](https://react.dev/learn/creating-a-react-app)
- [MDN: Secure cookie configuration](https://developer.mozilla.org/en-US/docs/Web/Security/Practical_implementation_guides/Cookies)
- [Can I use: cookie prefixes `__Host-` e `__Secure-`](https://caniuse.com/mdn-http_headers_set-cookie_host_secure_prefixes)
- [HTTP Extensions, issue 2605 (cookies `Secure` e `__Host-` no localhost)](https://github.com/httpwg/http-extensions/issues/2605)
- [WebKit, bug 232088 (Safari e cookies `Secure` no localhost)](https://bugs.webkit.org/show_bug.cgi?id=232088)
- [web.dev: First-party cookie recipes](https://web.dev/articles/first-party-cookie-recipes)
- [web.dev: Use HTTPS for local development](https://web.dev/i18n/zh/how-to-use-local-https/)
- [vite-plugin-mkcert](https://npmjs.com/package/vite-plugin-mkcert)
- [@vitejs/plugin-basic-ssl](https://docsearch.algolia.com/mcp/docs/repo/vitejs/vite-plugin-basic-ssl)
- [Spring Security 7: CSRF (Single-Page Applications)](https://docs.spring.io/spring-security/reference/7.0/servlet/exploits/csrf.html)
- [dbi services: evitar CORS no dev com o proxy do Vite](https://www.dbi-services.com/blog/avoid-cors-requests-in-development-mode-with-vite/)
- [Okta: Spring Boot e SPA na mesma origem](https://developer.okta.com/blog/2021/10/04/spring-boot-spa)
- [Grails: SPA com Vite servida pela mesma origem](https://grails.apache.org/guides/grails-vite-spa/8/guide/index.html)
- [Lightpanda, issue 3477 (o Chromium aceita `Secure` e `__Host-` no loopback)](https://github.com/lightpanda-io/browser/issues/3477)
- [Vite: `server.proxy`](https://vite.dev/config/server-options#server-proxy)
- [RFC 10017: OAuth 2.0 for Browser-Based Applications (front e API num domínio comum; BFF)](https://datatracker.ietf.org/doc/rfc10017/)
- [MDN: Set-Cookie](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Set-Cookie)
- [Playwright: setup e teardown (projetos de setup)](https://playwright.dev/docs/test-global-setup-teardown)
- [RFC 6761: nomes de domínio de uso especial (`.test`)](https://www.rfc-editor.org/rfc/rfc6761)
- [HeroUI: migração de estilos (`@heroui/styles` sem React)](https://heroui.com/en/docs/react/migration/styling)
- [HeroUI: frameworks (Vite)](https://heroui.com/en/docs/react/getting-started/frameworks)
- [HeroUI: v3.0.0](https://heroui.com/docs/react/releases/v3-0-0)
- [InfoQ: a reescrita do HeroUI v3](https://infoq.com/news/2026/07/heroui-v3-rewrite)
- [NVD: CVE-2023-45857 (axios e o XSRF-TOKEN)](https://nvd.nist.gov/vuln/detail/cve-2023-45857)
- [Sophos: pacote npm do axios comprometido](https://sophos.com/en-us/blog/axios-npm-package-compromised-to-deploy-malware)
- [SANS: o ataque ao axios no npm](https://sans.org/blog/axios-npm-supply-chain-compromise-malicious-packages-remote-access-trojan)
- [CSA Singapura: alerta sobre o axios](https://www.csa.gov.sg/alerts-and-advisories/advisories/ad-2026-002/)
- [PostgreSQL 17: pg_trgm (índice para LIKE e ILIKE)](https://www.postgresql.org/docs/17/pgtrgm.html)
- [OWASP: Session Management Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html)
- [OWASP: Authentication Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Authentication_Cheat_Sheet.html)
- [MDN: expressões regulares com a flag `u`](https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/RegExp/unicode)
- [MDN: Unicode property escapes (`\p{...}`)](https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Regular_expressions/Unicode_character_class_escape)

## 11. Revisão

Revisada em 2026-12-14. Os achados, do mais grave ao menos grave, e o que mudou:

| # | Achado | Resultado |
|---|---|---|
| P1 | Cada execução do Playwright criaria uma **Empresa**: um banco novo e uma linha a mais na tela de **Empresas** da demo | D11: uma **Empresa** por execução (projeto de setup), a marca `e2e-` e `@e2e.test` e um script de limpeza que recusa o que não tem a marca |
| P2 | Faltava decidir onde nascem os designs (apontado pelo Gustavo) | D12: Claude Design em alta fidelidade, com o CSS real do HeroUI, como primeira tarefa do plano |
| P3 | A RN-07 mandava a senha errada para o login e deixava o **Gestor** de uma **Empresa** suspensa "logado" sem nada funcionar | RN-07 refeita em quatro casos, decidida pelo `code` do erro; na suspensão, o front encerra a **Sessão** e vai para o login |
| A1 | O **Usuário** do autenticador não tem nome: a **Sessão** da "Plataforma" não teria o que mostrar | RF-07: o rótulo "Admin da plataforma" |
| A2 | Duplo clique no **Check-in** e no **Checkout** | RN-08: o botão fica desabilitado durante a chamada |
| A3 | Recursos de fora (CDN) nas telas, em especial na que recebe o token | Requisito de segurança: tudo no bundle |
| A4 | O front depende da API e do `docker-compose.yml` de outro repositório | D2 e ADR 0018: o README do front explica como subir tudo |
| A5 | Conceitos que faltavam para o Gustavo defender o assunto | Seção 6: biblioteca de componentes e Tailwind, *interceptors*, teste de ponta a ponta e cadeia de suprimentos |

**Conferido no código e OK:**
- o cadastro de **Empresa** é síncrono e já devolve ACTIVE ou FAILED;
- a escolha de **Empresa** do login já traz os nomes;
- o `/auth` fica fora do filtro da **Empresa**, o que permite o logout de uma **Empresa** suspensa;
- nenhuma decisão contradiz as ADRs anteriores.

**ADRs criados:**
- [0017](../decisoes/0017-front-e-api-na-mesma-origem.md): front e API na mesma origem, com um proxy reverso (D3). Resolve a consequência "CORS no `dev`" da 0012.
- [0018](../decisoes/0018-front-em-repositorio-separado.md): o front num repositório separado (D2).
- [0019](../decisoes/0019-pilha-do-front.md): React, HeroUI, Tailwind e axios, com versões exatas (D1, D5, D6, D10).

As demais decisões (D4, D7, D8, D9, D11, D12) ficam só nesta análise: são fáceis de reverter ou não surpreendem quem lê o código.

### Revisão do design (2026-12-15)
Ao ver as telas, o Gustavo apontou:

| # | Achado | Resultado |
|---|---|---|
| R1 | Sem busca na lista de **Empresas**, que pode ter milhares | D13: busca no servidor, com filtro de status e paginação |
| R2 | A escolha de **Empresa** do **Admin** no login não escala | D14 e [ADR 0020](../decisoes/0020-admin-escolhe-a-empresa-no-login-com-busca.md): a escolha ganha busca no front; trocar continua sendo sair e entrar |
| R3 | As outras listas também ajudam com busca | RN-09: busca no front, porque a API devolve a lista inteira |
| R4 | As telas de senha devem conferir as regras certas | RN-09: as mesmas regras do `PasswordPolicy`, em regex Unicode |
| R5 | O fundo não ocupava a tela toda, e os diálogos abriam sobre uma tela branca | Design: fundo na janela inteira, conteúdo centralizado em 1120 px, diálogo sobre a tela de origem |
| R6 | A visão do **Consultor** não aparecia no design | Design: uma linha própria, com **Unidades**, **Tabela de preços** e **Estadias** sem os botões de alterar |
| R7 | Definir uma versão nova da **Tabela de preços** não funcionava no design | Design: o ciclo inteiro funciona (abrir, validar com as regras do `PriceRatesRequest`, salvar e virar a vigente). A API só expõe a versão vigente, então a tela não mostra o histórico |
