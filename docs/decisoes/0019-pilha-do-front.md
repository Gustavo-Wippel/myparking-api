# 0019: Fazer o front com React, HeroUI, Tailwind e axios, com versões exatas

- **Status:** aceito
- **Data:** 2026-12-14
- **Decidido por:** Gustavo
- **Análise de origem:** [004](../analises/004-front.md)

## Contexto e problema
O front existe para mostrar o backend na apresentação do PDI: o esforço vai para a integração com a API, e não para o visual. É preciso escolher o framework, a biblioteca de componentes e o cliente HTTP. A escolha prende o projeto, porque trocar depois é reescrever as telas.

## Fatores de decisão
- Ferramentas pedidas no mercado.
- Telas apresentáveis com pouco trabalho.
- O CSRF e o tratamento de erros ([0012](0012-jwt-em-cookie-httponly.md)) precisam ficar visíveis no código, para o Gustavo explicá-los.
- O risco da cadeia de suprimentos do npm: em março de 2026, versões maliciosas do axios ficaram cerca de três horas no npm.

## Opções consideradas
1. React + TypeScript + Vite, com HeroUI, Tailwind, axios e React Router
2. React + TypeScript + Vite, com Pico.css e um módulo próprio sobre o `fetch`
3. Vue + TypeScript + Vite
4. HTML e JavaScript, sem framework

## Decisão
Escolhida: **opção 1**, com estas peças:
- **HeroUI v3** como biblioteca de componentes. Ele exige o React 19 e o Tailwind v4.
- **Tailwind CSS** para o layout em volta dos componentes.
- **axios** para as requisições.
- **React Router 8** no modo declarativo (as rotas como componentes, sem o modo *framework*). A análise dizia 7; na T3.1 (2026-12-15), o Gustavo escolheu o 8, a versão principal atual, lançada em junho de 2026. No modo declarativo, o código é o mesmo, e começar na versão anterior só adiaria uma migração. O 8 exige o Node 22.22 ou mais novo.
- **TypeScript 7** (o compilador reescrito em Go), pela regra da última versão estável. No front, ele só confere os tipos: quem transforma o código para o navegador é o Vite.
- **Versões exatas** no `package.json`, sem faixas como `^`.

O CSRF continua visível no código: o módulo `api.ts` declara por escrito a configuração do XSRF do axios, e os *interceptors* tratam o `ProblemDetail` e a RN-07 da análise 004 num lugar só.

### Consequências
- **Boas:**
  - Telas com cara de produto, sem escrever CSS de componente.
  - O visual do HeroUI v3 está num pacote só de CSS (`@heroui/styles`), que o design no Claude Design usa na mesma versão (D12 da análise 004).
  - Atualizar uma dependência vira uma decisão consciente.
- **Ruins (e como lidamos com elas):**
  - O axios lê o `XSRF-TOKEN` e manda o header sozinho, o que esconderia o CSRF. Mitigação: a configuração explícita no `api.ts`.
  - O axios é uma dependência a mais, com um histórico de ataque. Mitigação: a versão exata, fora das maliciosas (1.14.1 e 0.30.4), e atualizações só por decisão.
  - Versões exatas também atrasam as correções de segurança: atualizar é trabalho manual.
  - O HeroUI v3 é recente, uma reescrita de 2026, e pode ter menos exemplos que bibliotecas mais antigas.

## Prós e contras das opções
### React, HeroUI, Tailwind e axios
- Bom, porque é a combinação mais pedida e entrega telas prontas.
- Ruim, porque são mais conceitos e dependências, e o axios esconde o CSRF se não for configurado à vista.

### React, Pico.css e `fetch` próprio
- Bom, porque tem poucas dependências, e o CSRF fica escrito à mão em cerca de 50 linhas.
- Ruim, porque o visual fica simples e personalizar dá mais trabalho.

### Vue
- Bom, porque é mais simples de ler.
- Ruim, porque é menos pedido que o React.

### HTML e JavaScript puros
- Bom, porque não há nada a aprender além do navegador.
- Ruim, porque, com umas 12 telas, formulários e rotas, vira código repetido e frágil.

## Referências
- [React Router: atualizando do 7 para o 8](https://reactrouter.com/upgrading/v7)
- [Remix: React Router v8](https://remix.run/blog/react-router-v8)
- [InfoQ: TypeScript 7](https://www.infoq.com/news/2026/08/typescript-7-released/)
- [React: Build a React app from Scratch](https://react.dev/learn/build-a-react-app-from-scratch)
- [HeroUI v3.0.0](https://heroui.com/docs/react/releases/v3-0-0)
- [HeroUI: migração de estilos (`@heroui/styles`)](https://heroui.com/en/docs/react/migration/styling)
- [NVD: CVE-2023-45857 (axios e o XSRF-TOKEN)](https://nvd.nist.gov/vuln/detail/cve-2023-45857)
- [Sophos: pacote npm do axios comprometido](https://sophos.com/en-us/blog/axios-npm-package-compromised-to-deploy-malware)
- [SANS: o ataque ao axios no npm](https://sans.org/blog/axios-npm-supply-chain-compromise-malicious-packages-remote-access-trojan)
