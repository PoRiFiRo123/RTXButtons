#!/usr/bin/env bash
# Runs the migrations and the scenario test on a throwaway local Postgres 16 with a stub of Supabase's auth schema.
set -euo pipefail
B=${PG_BIN:-/usr/lib/postgresql/16/bin}; D=$(mktemp -d); here=$(cd "$(dirname "$0")" && pwd)
trap '"$B/pg_ctl" -D "$D/data" stop -m fast >/dev/null 2>&1 || true; rm -rf "$D"' EXIT
"$B/initdb" -D "$D/data" -A trust -U postgres >/dev/null
"$B/pg_ctl" -D "$D/data" -o "-k $D -p 5499 -c listen_addresses=" -l "$D/log" start >/dev/null
P="psql -h $D -p 5499 -U postgres -q -v ON_ERROR_STOP=1"
$P -c "create database t"
$P -d t <<'SQL'
create role anon nologin; create role authenticated nologin; create role service_role nologin;
create schema auth;
create table auth.users (id uuid primary key, email text, raw_user_meta_data jsonb default '{}'::jsonb);
create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('request.jwt.claim.sub', true), '')::uuid $$;
grant usage on schema auth, public to authenticated, anon;
alter default privileges in schema public grant all on tables to authenticated;
alter default privileges in schema public grant all on sequences to authenticated;
SQL
for f in "$here"/../migrations/*.sql; do $P -d t -f "$f" >/dev/null 2>&1 || $P -d t -f "$f"; done
out=$($P -d t -f "$here/rides_test.sql" 2>&1) || { echo "$out" | grep -E "FAILED|ERROR" ; echo "rides test: FAILED"; exit 1; }
echo "$out" | grep -c "NOTICE:  ok:" | xargs -I{} echo "{} checks passed"
echo "rides test: OK"
