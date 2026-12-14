#!/usr/bin/env bash
# Roda uma vez, na primeira subida com o volume vazio (docker-entrypoint-initdb.d).
# Cria um banco e um usuário por serviço; as senhas vêm do .env via docker-compose.
set -euo pipefail

: "${AICORE_DB_PASSWORD:?defina AICORE_DB_PASSWORD no .env}"
: "${LITELLM_DB_PASSWORD:?defina LITELLM_DB_PASSWORD no .env}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname postgres \
  -v aicore_pw="$AICORE_DB_PASSWORD" -v litellm_pw="$LITELLM_DB_PASSWORD" <<'SQL'
CREATE ROLE aicore LOGIN PASSWORD :'aicore_pw';
CREATE DATABASE aicore OWNER aicore;
REVOKE ALL ON DATABASE aicore FROM PUBLIC;

CREATE ROLE litellm LOGIN PASSWORD :'litellm_pw';
CREATE DATABASE litellm OWNER litellm;
REVOKE ALL ON DATABASE litellm FROM PUBLIC;
SQL

# A extensão é criada pelo superusuário; o aicore só a usa.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname aicore \
  -c "CREATE EXTENSION IF NOT EXISTS vector;"
