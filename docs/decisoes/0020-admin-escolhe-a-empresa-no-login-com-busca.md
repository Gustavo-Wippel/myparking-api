# 0020: O Admin escolhe a Empresa no login, numa lista com busca no front

- **Status:** aceito
- **Data:** 2026-12-15
- **Decidido por:** Gustavo
- **Análise de origem:** [004](../analises/004-front.md) (D14, na revisão do design)
- **Mantém:** a [0014](0014-admin-com-acesso-a-todas-as-empresas.md) (o **Admin** escolhe no login a "Plataforma" ou qualquer **Empresa** `ACTIVE`) e a RN-06 da análise 003 (trocar de **Empresa** é sair e entrar)

## Contexto e problema
Pela 0014, o **Admin da plataforma** escolhe no login a "Plataforma" ou uma **Empresa** `ACTIVE`. O `POST /auth/login` devolve a ele todas as **Empresas** ativas, em ordem de nome. Na revisão do design, o Gustavo apontou que vão existir milhares de **Empresas**: uma lista sem busca não serve.

## Fatores de decisão
- Facilidade para o **Admin** (o argumento do Gustavo).
- Superfície de ataque: uma rota acessível **antes** da **Sessão** existir é um alvo a mais.
- Trocar de contexto sem a senha deixa um cookie roubado pular de **Empresa** em **Empresa**.
- O tamanho da resposta do login com milhares de **Empresas**.

## Opções consideradas
1. **Um botão "Entrar" na lista de Empresas da Plataforma, sem pedir a senha**, com a **Sessão** nova herdando o prazo da anterior.
2. **O mesmo botão, pedindo a senha de novo** (reautenticação).
3. **A escolha do login, com busca no servidor:** uma rota nova recebe o tíquete do login e o termo da busca.
4. **A escolha do login, com busca no front** sobre a lista que o login já devolve.

## Decisão
Escolhida: **opção 4**.

- O login do **Admin** continua mostrando a escolha: a "Plataforma" primeiro e depois as **Empresas** ativas.
- A tela de escolha ganha um campo que filtra a lista por nome ou slug, ignorando maiúsculas e acentos. A API não muda.
- Trocar de **Empresa** continua sendo sair e entrar, com a senha, para todos os **Perfis**.

O Gustavo chegou a escolher a opção 2 e voltou atrás ao ver o design: "pra entrar na empresa não vai ter esse botão, melhor botar só no login inicial, fica mais fácil pro Admin".

### Consequências
- **Boas:**
  - Nenhuma rota nova, e nada novo acessível antes da **Sessão**.
  - Trocar de **Empresa** exige a senha, o que é a reautenticação da D6 da análise 003 valendo também para o **Admin**.
  - A busca é instantânea, porque a lista já está no navegador.
- **Ruins (e como lidamos com elas):**
  - **A resposta do login cresce com o número de Empresas.** Cada uma ocupa uns 80 bytes de JSON: com 5.000, são uns 400 KB, cerca de 60 KB com gzip. Mitigação: se passar de dezenas de milhares, migrar para a opção 3. Fica como risco na análise 004.
  - **O tíquete da escolha vale 2 minutos.** Se o **Admin** demorar na busca, digita a senha de novo. Com a busca no navegador, isso só acontece se ele largar a tela.

## Prós e contras das opções
### Botão "Entrar", sem senha
- Bom, porque é o mais rápido.
- Ruim, porque quem tem o cookie troca de **Empresa** à vontade até a **Sessão** vencer.

### Botão "Entrar", com senha
- Bom, porque cada troca é uma autenticação de verdade e a lista da Plataforma já tem busca.
- Ruim, porque cria uma rota nova de troca de **Sessão** e um caminho de entrada que só o **Admin** tem.

### Escolha do login, busca no servidor
- Bom, porque escala para qualquer número de **Empresas**.
- Ruim, porque cria uma rota acessível só com o tíquete, antes da **Sessão**.

### Escolha do login, busca no front
- Bom, porque não muda a API e mantém um caminho de entrada só, igual para todos.
- Ruim, porque a resposta do login cresce com o número de **Empresas**.

## Referências
- [OWASP: Session Management Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html)
- [OWASP: Authentication Cheat Sheet (reautenticação)](https://cheatsheetseries.owasp.org/cheatsheets/Authentication_Cheat_Sheet.html)
- [MDN: compressão HTTP](https://developer.mozilla.org/en-US/docs/Web/HTTP/Guides/Compression)
