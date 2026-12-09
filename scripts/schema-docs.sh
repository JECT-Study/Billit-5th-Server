#!/usr/bin/env bash
# Flyway migration을 빈 PostgreSQL에 적용하고 tbls로 docs/schema를 생성하거나 검사합니다.
# 사용법: scripts/schema-docs.sh [generate|check]
set -euo pipefail

mode="${1:-generate}"
case "$mode" in
  generate) tbls_args=(doc --config tbls.yml --rm-dist) ;;
  check) tbls_args=(diff --config tbls.yml) ;;
  *)
    echo "사용법: $0 [generate|check]" >&2
    exit 2
    ;;
esac

root="$(cd "$(dirname "$0")/.." && pwd)"
postgres_image="postgres:17-alpine"
flyway_image="flyway/flyway:11-alpine"
tbls_image="ghcr.io/k1low/tbls:v1.97.0"
suffix="$$"
network="billit-schema-docs-$suffix"
db="billit-schema-docs-db-$suffix"

cleanup() {
  docker rm -f "$db" >/dev/null 2>&1 || true
  docker network rm "$network" >/dev/null 2>&1 || true
}
trap cleanup EXIT

docker network create "$network" >/dev/null
docker run -d --name "$db" --network "$network" \
  -e POSTGRES_DB=billit -e POSTGRES_USER=postgres -e POSTGRES_PASSWORD=postgres \
  "$postgres_image" >/dev/null

for _ in $(seq 1 30); do
  if docker exec "$db" pg_isready -h 127.0.0.1 -U postgres -d billit >/dev/null 2>&1; then
    break
  fi
  sleep 1
done

docker run --rm --network "$network" \
  -v "$root/src/main/resources/db/migration:/flyway/sql:ro" \
  "$flyway_image" \
  -url="jdbc:postgresql://$db:5432/billit" -user=postgres -password=postgres \
  -locations=filesystem:/flyway/sql -validateMigrationNaming=true \
  -outOfOrder=false -baselineOnMigrate=false -connectRetries=10 \
  migrate >/dev/null

docker run --rm --network "$network" \
  -v "$root:/work" -w /work \
  -e TBLS_DSN="postgres://postgres:postgres@$db:5432/billit?sslmode=disable" \
  "$tbls_image" "${tbls_args[@]}"
