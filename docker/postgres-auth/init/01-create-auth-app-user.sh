#!/bin/bash
# Executado pela imagem oficial do PostgreSQL só na primeira inicialização (volume vazio),
# conectado como o superusuário POSTGRES_USER (auth_admin).
#
# Cria o usuário que a API usa para acessar o autenticador: pode fazer login e é dono do
# banco `autenticador`, mas não é superusuário (ADR 0004).
set -e

: "${AUTH_DB_PASSWORD:?A variável AUTH_DB_PASSWORD é obrigatória}"

# A senha vai como variável do psql (-v) e é usada com :'...', que o psql escapa como literal.
# O heredoc entre aspas ('EOSQL') impede o bash de expandir qualquer coisa dentro do SQL.
psql -v ON_ERROR_STOP=1 \
     --username "$POSTGRES_USER" \
     --dbname "$POSTGRES_DB" \
     -v app_password="$AUTH_DB_PASSWORD" \
     -v db_name="$POSTGRES_DB" <<-'EOSQL'
	CREATE ROLE parking_auth_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD :'app_password';
	ALTER DATABASE :"db_name" OWNER TO parking_auth_app;
EOSQL

echo "parking_auth_app criado e definido como dono do banco $POSTGRES_DB"
