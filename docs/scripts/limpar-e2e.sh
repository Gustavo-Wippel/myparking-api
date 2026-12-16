#!/usr/bin/env bash
# Apaga do dev o que os testes E2E do front criaram (plano 004, T1.3; análise 004, D11).
#
# Uso, na raiz do repositório da API (o `npm run e2e` do front chama no fim):
#   docs/scripts/limpar-e2e.sh
#
# O que é "do teste" (a marca), e nada além disso:
#   - no autenticador: as Empresas com slug e2e-* (com o histórico de status, os Vínculos e as Sessões delas)
#     e os Usuários com e-mail @e2e.test (com as Sessões, os tíquetes de login e os links de senha deles);
#   - no postgres-tenants: os bancos parking_e2e_* e os papéis de cada um: parking_e2e_*_owner e parking_e2e_*_app
#     (ADR 0021) e o parking_e2e_*_user das Empresas criadas antes dele.
#
# As travas:
#   1. Só fala com os containers do docker-compose.yml (myparking-db-auth e myparking-db-tenants) no Docker desta
#      máquina: recusa um DOCKER_HOST remoto. Nunca recebe host, porta ou senha.
#   2. Os nomes saem de consultas filtradas pela marca, e cada nome é conferido DE NOVO por uma regex antes do
#      DROP. DROP DATABASE não aceita parâmetro ($1): o nome é um identificador, entra no texto do comando. A
#      defesa é a mesma do TenantDatabaseNames: uma lista permitida (allowlist) do formato, e o nome ainda vai
#      entre aspas de identificador (:"nome" do psql).
#   3. O autenticador é limpo numa transação: se uma chave estrangeira apontar para algo fora da marca (um
#      Usuário @e2e.test que alterou uma Empresa comum, por exemplo), o PostgreSQL recusa e nada é apagado.
#
# Pode rodar com a API no ar e quantas vezes quiser: sem nada marcado, não apaga nada.
set -euo pipefail

AUTH_CONTAINER=myparking-db-auth
TENANTS_CONTAINER=myparking-db-tenants
DB_NAME_REGEX='^parking_e2e_[a-z0-9_]{1,41}$'
ROLE_NAME_REGEX='^parking_e2e_[a-z0-9_]{1,41}_(owner|app|user)$'

if [ -n "${DOCKER_HOST:-}" ] && [[ ! "$DOCKER_HOST" =~ ^(unix|npipe):// ]]; then
  echo "DOCKER_HOST aponta para outra máquina ($DOCKER_HOST). Este script só limpa o dev local." >&2
  exit 1
fi
for container in "$AUTH_CONTAINER" "$TENANTS_CONTAINER"; do
  if [ "$(docker inspect -f '{{.State.Running}}' "$container" 2>/dev/null)" != "true" ]; then
    echo "O container $container não está rodando. Suba o dev com: docker compose up -d --wait" >&2
    exit 1
  fi
done

# psql dentro do container, pelo socket local, com o superusuário criado pelo docker-compose.yml.
# -X: ignora o .psqlrc; -A -t: só os valores, sem cabeçalho; ON_ERROR_STOP: o primeiro erro interrompe.
auth_sql() { docker exec -i "$AUTH_CONTAINER" psql -X -A -t -q -v ON_ERROR_STOP=1 -U auth_admin -d autenticador "$@"; }
tenants_sql() { docker exec -i "$TENANTS_CONTAINER" psql -X -A -t -q -v ON_ERROR_STOP=1 -U tenants_admin -d postgres "$@"; }

# 1. O autenticador, numa transação. Sem ON DELETE CASCADE nas chaves (de propósito): os filhos saem antes dos pais.
counts=$(auth_sql <<'SQL'
BEGIN;
CREATE TEMP TABLE e2e_tenant ON COMMIT DROP AS
    SELECT id FROM tenant WHERE slug ~ '^e2e-[a-z0-9]+(-[a-z0-9]+)*$';
CREATE TEMP TABLE e2e_user ON COMMIT DROP AS
    SELECT id FROM app_user WHERE email ~ '@e2e\.test$' AND NOT platform_admin;

DELETE FROM user_session
 WHERE tenant_id IN (SELECT id FROM e2e_tenant) OR user_id IN (SELECT id FROM e2e_user);
DELETE FROM login_ticket   WHERE user_id IN (SELECT id FROM e2e_user);
DELETE FROM password_token WHERE user_id IN (SELECT id FROM e2e_user);
DELETE FROM membership
 WHERE tenant_id IN (SELECT id FROM e2e_tenant) OR user_id IN (SELECT id FROM e2e_user);
DELETE FROM tenant_status_history WHERE tenant_id IN (SELECT id FROM e2e_tenant);
DELETE FROM tenant   WHERE id IN (SELECT id FROM e2e_tenant);
DELETE FROM app_user WHERE id IN (SELECT id FROM e2e_user);

SELECT (SELECT count(*) FROM e2e_tenant) || ' ' || (SELECT count(*) FROM e2e_user);
COMMIT;
SQL
)
read -r tenants_deleted users_deleted <<< "$counts"

# 2. Os bancos e os logins das Empresas. Pelo catálogo do servidor, e não pelo cadastro: assim também some um banco
#    que ficou órfão (um provisionamento que falhou no meio, ou uma limpeza interrompida depois do passo 1).
databases_deleted=0
while read -r database; do
  [ -z "$database" ] && continue
  if [[ ! "$database" =~ $DB_NAME_REGEX ]]; then
    echo "Nome de banco fora do padrão, ignorado: $database" >&2
    continue
  fi
  # WITH (FORCE), PostgreSQL 13+: encerra as conexões abertas no banco (o pool da API, se ela estiver no ar) antes
  # de apagá-lo. Sem isso, o DROP falha com "is being accessed by other users".
  tenants_sql -v name="$database" <<'SQL'
DROP DATABASE IF EXISTS :"name" WITH (FORCE);
SQL
  databases_deleted=$((databases_deleted + 1))
done < <(tenants_sql -c "SELECT datname FROM pg_database WHERE datname ~ '^parking_e2e_'")

roles_deleted=0
while read -r role; do
  [ -z "$role" ] && continue
  if [[ ! "$role" =~ $ROLE_NAME_REGEX ]]; then
    echo "Nome de login fora do padrão, ignorado: $role" >&2
    continue
  fi
  tenants_sql -v name="$role" <<'SQL'
DROP ROLE IF EXISTS :"name";
SQL
  roles_deleted=$((roles_deleted + 1))
done < <(tenants_sql -c "SELECT rolname FROM pg_roles WHERE rolname ~ '^parking_e2e_'")

echo "Limpeza dos testes E2E: $tenants_deleted Empresa(s) e $users_deleted Usuário(s) no autenticador;" \
  "$databases_deleted banco(s) e $roles_deleted login(s) no postgres-tenants."
