#!/usr/bin/env bash
# Gera tráfego de leitura nas Empresas de demonstração, para o dashboard "MyParking API" do Grafana ter o que
# mostrar (plano 006, T4.1 e T4.2).
#
# Uso, na raiz do repositório da API, com a API do dev no ar:
#   docs/scripts/gerar-trafego.sh                 # 30 rodadas em demo-a e em demo-b
#   docs/scripts/gerar-trafego.sh 60 demo-a       # 60 rodadas só em demo-a
#
# O que cada rodada faz, só com leituras (nada muda nos dados das Empresas):
#   GET /units, GET /units/occupancy, GET /tenant/info e GET /vehicle-catalog;
#   GET /units/0, um 404 de propósito: o painel de erros 4xx também ganha uma linha.
#
# Entra como o Admin do .env (login_admin do login.sh, sem exibir a senha), uma Empresa por vez. Entrar numa
# Empresa atualiza o último acesso do Admin lá (como na tela). O pote de cookies é temporário e some no fim.
set -euo pipefail
cd "$(dirname "$0")/../.."

rounds="${1:-30}"
shift || true
tenants=("$@")
if [ "${#tenants[@]}" -eq 0 ]; then
  tenants=(demo-a demo-b)
fi

MYPARKING_COOKIES="$(mktemp)"
export MYPARKING_COOKIES
trap 'rm -f "$MYPARKING_COOKIES"' EXIT
# shellcheck source=login.sh
source docs/scripts/login.sh

status() { curl -sS -o /dev/null -w '%{http_code}' -b "$MYPARKING_COOKIES" "$MYPARKING_URL$1"; }

for tenant in "${tenants[@]}"; do
  login_admin > /dev/null
  if ! choose "$tenant" | grep -q 'HTTP 200'; then
    echo "Não entrou na Empresa $tenant: confira o slug e se a API do dev está no ar." >&2
    exit 1
  fi
  declare -A seen=()
  for ((i = 1; i <= rounds; i++)); do
    for path in /units /units/occupancy /tenant/info /vehicle-catalog /units/0; do
      code=$(status "$path")
      seen[$code]=$(( ${seen[$code]:-0} + 1 ))
    done
  done
  summary=""
  for code in "${!seen[@]}"; do summary+=" $code×${seen[$code]}"; done
  echo "$tenant: $rounds rodadas ->$summary"
  unset seen
  api POST /auth/logout "" > /dev/null
done
