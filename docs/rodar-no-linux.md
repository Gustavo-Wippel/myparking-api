# Rodar o MyParking no Linux (API e front)

O projeto roda no Linux sem adaptação: os scripts de `docs/scripts/` são em bash e o Docker roda nativo. Este guia vai do zero até as telas abertas, e lista os três tropeços comuns no Linux.

Os comandos de instalação são do Ubuntu e do Debian. Em outra distribuição, troque o `apt` pelo gerenciador dela; o resto é igual.

## 1. O que instalar

| Ferramenta | Versão | Para quê |
|---|---|---|
| JDK | 21 | A API. O `./mvnw` baixa o Maven sozinho |
| Node.js | 22.22 ou mais nova | O front. O `.npmrc` faz o `npm ci` falhar num Node mais velho |
| Docker Engine com o plugin `compose` | — | Os dois Postgres, o Mailpit e o Grafana |
| git, curl e openssl | — | Clonar, os scripts e gerar os segredos do `.env` |
| Chrome ou Chromium | — | As telas. O cookie `__Host-session` funciona em `http://localhost` no Chrome e no Edge; o Safari recusa |

```bash
sudo apt update
sudo apt install -y openjdk-21-jdk git curl openssl
```

- **Node 22.22+:** o `apt` do Ubuntu costuma trazer um Node mais velho. Instale pelo [nvm](https://github.com/nvm-sh/nvm) (`nvm install 22`) ou pelo [site do Node](https://nodejs.org/en/download).
- **Docker:** siga a [instalação oficial do Docker Engine](https://docs.docker.com/engine/install/) para a sua distribuição, que já inclui o plugin `docker compose`.

Confira:

```bash
java -version            # 21
node -v                  # v22.22 ou mais nova
docker compose version
```

## 2. Antes de subir: os três tropeços do Linux

**a) O Docker sem `sudo`.** Os scripts (`docker exec`) e os testes de integração (Testcontainers) chamam o Docker com o seu usuário. Coloque-o no grupo `docker` uma vez e entre de novo na sessão ([pós-instalação oficial](https://docs.docker.com/engine/install/linux-postinstall/)):

```bash
sudo usermod -aG docker $USER
# saia da sessão e entre de novo; depois, confira:
docker run --rm hello-world
```

**b) A porta 5432 ocupada.** Muitas distribuições já trazem um Postgres instalado como serviço, na 5432, a mesma porta do `postgres-auth`. Veja quem está nas portas do projeto:

```bash
ss -ltnp | grep -E ':(5432|5433|1025|8025|3000|4317|4318|8080|5173)\b'
```

Se o Postgres da máquina aparecer na 5432, pare-o enquanto usa o projeto (`sudo systemctl stop postgresql`) ou desligue-o de vez (`sudo systemctl disable --now postgresql`).

**c) A permissão de execução.** O `mvnw` e os scripts estão marcados como executáveis no Git, então um clone novo já roda `./mvnw`. Num clone feito antes dessa correção, aparece `Permission denied`; resolva com `chmod +x mvnw docs/scripts/*.sh`, ou chame pelo interpretador (`sh mvnw ...`, `bash docs/scripts/zerar-dev.sh`).

## 3. Clonar os dois repositórios lado a lado

O front procura a API em `../api`: clone a API numa pasta chamada `api`.

```bash
mkdir myparking && cd myparking
git clone https://github.com/Gustavo-Wippel/myparking-api.git api
git clone https://github.com/Gustavo-Wippel/myparking-web.git
```

## 4. O `.env` da API

O `.env` guarda as senhas e as chaves, e nunca vai para o Git (ADR 0004). O Docker Compose e o perfil `dev` da API leem o mesmo arquivo.

```bash
cd api
cp .env.example .env
```

As senhas dos bancos já vêm preenchidas com valores de desenvolvimento. Faltam cinco valores, que ficam vazios no modelo de propósito. Os comandos abaixo os geram direto no arquivo, sem exibi-los na tela:

```bash
sed -i "s|^TENANT_CREDENTIALS_KEY=$|TENANT_CREDENTIALS_KEY=$(openssl rand -base64 32)|" .env
sed -i "s|^JWT_SECRET=$|JWT_SECRET=$(openssl rand -base64 32)|" .env
sed -i "s|^ADMIN_PASSWORD=$|ADMIN_PASSWORD=Admin-$(openssl rand -hex 16)-9#|" .env
sed -i "s|^GRAFANA_ADMIN_PASSWORD=$|GRAFANA_ADMIN_PASSWORD=$(openssl rand -hex 16)|" .env
```

O `ADMIN_EMAIL` já vem como `admin@myparking.local`. O prefixo e o sufixo da senha do Admin garantem as regras de senha (maiúscula, número e caractere especial). Para ver as senhas que você vai digitar no login:

```bash
grep -E '^(ADMIN|GRAFANA)_' .env
```

## 5. Subir a API

```bash
docker compose up -d --wait     # os dois Postgres, o Mailpit e o Grafana
./mvnw spring-boot:run          # a API na 8080, já com o perfil dev
```

Na primeira subida, o seed do `dev` cria o Admin do `.env`, as Empresas demo-a e demo-b e os Gestores delas. Os Convites dos Gestores chegam no Mailpit.

Deixe esse terminal aberto: é o log da API.

## 6. Subir o front

Em outro terminal:

```bash
cd ../myparking-web
npm ci --ignore-scripts
npm run dev                     # http://localhost:5173
```

## 7. Os endereços

| O quê | Endereço | Login |
|---|---|---|
| As telas | http://localhost:5173 | O Admin do `.env`, ou um Gestor depois de aceitar o Convite |
| O Mailpit (os e-mails) | http://localhost:8025 | Sem login |
| O Grafana | http://localhost:3000 | `GRAFANA_ADMIN_USER` e `GRAFANA_ADMIN_PASSWORD` do `.env` |
| A API direto, pelo `curl` | http://localhost:8080 | `source docs/scripts/login.sh` e depois `login_admin` |

Para o dashboard "MyParking API" ter movimento: `docs/scripts/gerar-trafego.sh`.

## 8. Testes

```bash
# API: unidade e integração (o Testcontainers sobe Postgres próprios; precisa do item 2a)
./mvnw verify

# Front: unidade, tipos e ponta a ponta (com a API, os bancos e o Mailpit no ar)
cd ../myparking-web
npm test
npm run typecheck
npx playwright install --with-deps chromium   # só na primeira vez; o --with-deps instala as bibliotecas do sistema (pede sudo)
npm run e2e
```

## 9. Zerar o `dev`

`docs/scripts/zerar-dev.sh` apaga os volumes do Docker (o autenticador, os bancos de todas as Empresas e os e-mails) e sobe os containers de novo. Na próxima subida da API, o seed recria tudo.

## Se algo der errado

| Sintoma | Causa provável |
|---|---|
| `permission denied while trying to connect to the Docker daemon socket` | O usuário fora do grupo `docker` (item 2a), ou a sessão ainda não foi reaberta |
| O `postgres-auth` não sobe: `address already in use` | O Postgres da máquina na 5432 (item 2b) |
| `./mvnw: Permission denied` | Um clone antigo, sem a permissão de execução (item 2c) |
| A API não sobe e reclama de `TENANT_CREDENTIALS_KEY` ou `JWT_SECRET` | O `.env` sem as chaves (passo 4) |
| `npm ci` falha com `EBADENGINE` | O Node mais velho que 22.22 (passo 1) |
| O login funciona, mas a tela seguinte volta para o login | O navegador recusou o cookie `__Host-session`: use o Chrome ou o Chromium |
