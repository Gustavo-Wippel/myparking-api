#!/usr/bin/env bash
# Zera o ambiente de dev antes de apresentar (plano 004, T1.2; análise 004, D9).
#
# Uso, na raiz do repositório da API:
#   docs/scripts/zerar-dev.sh          # pede confirmação
#   docs/scripts/zerar-dev.sh --sim    # sem perguntar (para um roteiro de ensaio)
#
# O que faz:
#   1. Recusa rodar com a API no ar: a API segura conexões abertas com os bancos (o pool do Hikari) e,
#      com os bancos apagados por baixo, ficaria num estado quebrado. Pare a API antes (Ctrl+C).
#   2. "docker compose down -v": para os containers e apaga os VOLUMES (auth-data e tenants-data). O -v é o
#      que apaga os dados: sem ele, os containers voltam com os bancos antigos.
#   3. "docker compose up -d --wait": sobe de novo e só devolve o terminal quando os healthchecks dos dois
#      Postgres passam (o pg_isready do docker-compose.yml).
#
# Depois, ao subir a API (./mvnw spring-boot:run), o seed do dev recria o Admin do .env, a demo-a e a demo-b, e
# manda os Convites dos dois Gestores para o Mailpit (http://localhost:8025).
set -euo pipefail

cd "$(dirname "$0")/../.."

API_URL="${MYPARKING_URL:-http://localhost:8080}"

if curl -s -o /dev/null --max-time 2 "$API_URL/auth/me"; then  # qualquer resposta, até um 401, é a API no ar
  echo "A API está no ar em $API_URL. Pare-a antes (Ctrl+C no terminal dela) e rode de novo." >&2
  exit 1
fi

if [ "${1:-}" != "--sim" ]; then
  echo "Isto apaga TODOS os dados do dev: o autenticador, os bancos de todas as Empresas e os e-mails do Mailpit."
  read -r -p "Digite ZERAR para continuar: " answer
  if [ "$answer" != "ZERAR" ]; then
    echo "Nada foi apagado."
    exit 0
  fi
fi

docker compose down -v
docker compose up -d --wait

echo
echo "Pronto: bancos vazios e prontos. Agora suba a API (./mvnw spring-boot:run);"
echo "ela recria o Admin, a demo-a e a demo-b, e os Convites chegam ao Mailpit (http://localhost:8025)."
