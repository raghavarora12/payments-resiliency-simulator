#!/bin/sh
# Runs once, automatically, on the postgres container's first-ever startup (empty data directory) -
# the official postgres image's own POSTGRES_USER/POSTGRES_PASSWORD/POSTGRES_DB env vars already
# create the "authorizer" role and authorizer_db (PLAN.md D5/D13); this script adds the second
# database + role that image-level mechanism can only create one of.
set -e # fail fast - a partially-created role/database is worse than a clear startup failure
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<-EOSQL
  CREATE ROLE clearing LOGIN PASSWORD '$CLEARING_DB_PASSWORD'; -- least-privilege owner of clearing_db only (D10)
  CREATE DATABASE clearing_db OWNER clearing; -- network-clearing-processor's settlement store (D5)
EOSQL
