#!/usr/bin/env bash
# Login na API pelo curl, com o cookie da Sessão e o token CSRF (plano 003, T2.3).
#
# Uso (carregue as funções no shell atual):
#   source docs/scripts/login.sh
#   login_admin                              # o Admin do .env, sem exibir a senha; depois escolhe:
#   choose plataforma                        #   a Sessão "Plataforma" (ou: choose demo-a)
#   login gestor@empresa.com                 # pede a senha sem ecoar; com uma Empresa só, entra direto
#   api GET  /auth/me
#   api POST /platform/tenants '{"name":"Estacionamento X","slug":"x","cnpj":"11222333000181"}'
#   logout
#
# Como funciona:
#   - O curl guarda os cookies num arquivo (o "pote" de cookies, -c/-b), como um navegador.
#   - O login devolve dois cookies: __Host-session (o JWT, HttpOnly) e XSRF-TOKEN (o token CSRF).
#   - Em toda requisição que altera dados, api() lê o XSRF-TOKEN do pote e o repete no header
#     X-XSRF-TOKEN: é o que um front faria (double-submit, ADR 0012).
#   - O curl trata localhost como seguro, então aceita os cookies "Secure" e "__Host-" em http://localhost.

MYPARKING_URL="${MYPARKING_URL:-http://localhost:8080}"
MYPARKING_COOKIES="${MYPARKING_COOKIES:-${TMPDIR:-/tmp}/myparking-cookies.txt}"

_myparking_csrf() {
  # Linhas do pote: domínio, flag, caminho, secure, expira, nome, valor.
  awk '$6 == "XSRF-TOKEN" { print $7 }' "$MYPARKING_COOKIES" 2>/dev/null | tail -n 1
}

login() {
  local email="$1" password="$2"
  if [ -z "$password" ]; then
    read -r -s -p "Senha de $email: " password && echo
  fi
  # A senha vai pelo stdin (--data @-), e não na linha de comando: assim ela não aparece no `ps`.
  local reply
  reply=$(printf '{"email":"%s","password":"%s"}' "$email" "$password" |
    curl -sS -c "$MYPARKING_COOKIES" -b "$MYPARKING_COOKIES" -H 'Content-Type: application/json' \
      --data @- -w '\nHTTP %{http_code}\n' "$MYPARKING_URL/auth/login")
  # Com várias opções (o Admin, o Consultor de várias Empresas), a resposta traz um tíquete de 2 minutos
  # para o segundo passo, choose(). Ele fica só nesta variável do shell, e não aparece na tela.
  MYPARKING_TICKET=$(printf '%s' "$reply" | sed -n 's/.*"ticket":"\([A-Za-z0-9_-]*\)".*/\1/p')
  printf '%s\n' "$reply" | sed 's/"ticket":"[^"]*"/"ticket":"***"/'
  if [ -n "$MYPARKING_TICKET" ]; then
    echo 'Escolha com: choose <slug da Empresa>  ou  choose plataforma (só o Admin)'
  fi
}

# O segundo passo do login (RN-06): o tíquete do login() e a escolha.
choose() {
  local tenant="$1" body
  if [ "$tenant" = "plataforma" ]; then
    body=$(printf '{"ticket":"%s"}' "$MYPARKING_TICKET")
  else
    body=$(printf '{"ticket":"%s","tenant":"%s"}' "$MYPARKING_TICKET" "$tenant")
  fi
  printf '%s' "$body" |
    curl -sS -c "$MYPARKING_COOKIES" -b "$MYPARKING_COOKIES" -H 'Content-Type: application/json' \
      --data @- -w '\nHTTP %{http_code}\n' "$MYPARKING_URL/auth/login/tenant"
}

login_admin() {
  local email password
  email=$(grep '^ADMIN_EMAIL=' .env | cut -d= -f2-)
  password=$(grep '^ADMIN_PASSWORD=' .env | cut -d= -f2-)
  login "$email" "$password"
}

api() {
  local method="$1" path="$2" body="$3"
  local args=(-sS -X "$method" -c "$MYPARKING_COOKIES" -b "$MYPARKING_COOKIES" -w '\nHTTP %{http_code}\n')
  if [ "$method" != "GET" ]; then
    args+=(-H "X-XSRF-TOKEN: $(_myparking_csrf)")
  fi
  if [ -n "$body" ]; then
    args+=(-H 'Content-Type: application/json' --data "$body")
  fi
  curl "${args[@]}" "$MYPARKING_URL$path"
}

logout() {
  api POST /auth/logout && rm -f "$MYPARKING_COOKIES"
}
