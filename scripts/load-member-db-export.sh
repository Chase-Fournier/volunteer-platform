#!/usr/bin/env bash
set -euo pipefail

csv="${1:?usage: load-member-db-export.sh <export.csv>}"
root="$(cd "$(dirname "$0")/.." && pwd)"
name=h4i-memberdb-export
tables=(academic_institutions academic_terms chapters partners volunteers academic_profiles volunteer_accounts
	project_roles projects project_engagements project_assignments leadership_assignments)
psql() { docker exec -i "$name" psql -q -v ON_ERROR_STOP=1 -U memberdb "$@"; }

docker rm -f "$name" >/dev/null 2>&1 || true
docker run -d --name "$name" -e POSTGRES_USER=memberdb -e POSTGRES_PASSWORD=memberdb -e POSTGRES_DB=memberdb \
	-p 127.0.0.1:5434:5432 postgres:17 >/dev/null
until docker exec "$name" psql -h 127.0.0.1 -U memberdb -c 'SELECT 1' >/dev/null 2>&1; do sleep 1; done

sed -n '/^CREATE TABLE/,/^);/p' "$root/src/test/resources/memberdb/schema.sql" | sed 's/ NOT NULL//' | psql
psql -c 'CREATE TABLE export_raw (t text, j json)'
psql -c '\copy export_raw FROM STDIN WITH (FORMAT csv, HEADER true)' < "$csv"
for t in "${tables[@]}"; do
	psql -c "INSERT INTO $t SELECT r.* FROM export_raw e, json_populate_record(NULL::$t, e.j) r WHERE e.t = '$t'"
done
psql -c 'DROP TABLE export_raw'

echo "Loaded into $name (localhost:5434):"
for t in "${tables[@]}"; do
	printf '  %-24s %s\n' "$t" "$(docker exec "$name" psql -At -U memberdb -c "SELECT count(*) FROM $t")"
done
