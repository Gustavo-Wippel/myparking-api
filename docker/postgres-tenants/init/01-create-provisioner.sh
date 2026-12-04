#!/bin/bash
# Executado pela imagem oficial do PostgreSQL só na primeira inicialização (volume vazio),
# conectado como o superusuário POSTGRES_USER (tenants_admin).
#
# Cria o usuário que a API usa SÓ para provisionar Empresas: pode criar bancos e usuários,
# mas não é superusuário (ADR 0004). No PostgreSQL 16+, CREATEROLE só gerencia os
# usuários que o próprio provisionador criou.
#
# Os bancos das Empresas NÃO são criados aqui: nascem pelo fluxo de provisionamento da API.
set -e

: "${PROVISIONER_DB_PASSWORD:?A variável PROVISIONER_DB_PASSWORD é obrigatória}"

psql -v ON_ERROR_STOP=1 \
     --username "$POSTGRES_USER" \
     --dbname "$POSTGRES_DB" \
     -v provisioner_password="$PROVISIONER_DB_PASSWORD" <<-'EOSQL'
	CREATE ROLE parking_provisioner LOGIN NOSUPERUSER CREATEDB CREATEROLE PASSWORD :'provisioner_password';
EOSQL

echo "parking_provisioner criado"
