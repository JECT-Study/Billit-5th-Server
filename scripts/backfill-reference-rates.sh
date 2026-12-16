#!/usr/bin/env bash
# 직전 N개월의 기준 환율을 Frankfurter에서 받아 reference_exchange_rate의 INSERT 문으로 출력합니다.
# 사용법: scripts/backfill-reference-rates.sh [개월 수, 기본 6] | psql "$DATABASE_URL"
# 같은 기준일의 행이 있으면 저장하지 않으므로 다시 실행해도 됩니다.
set -euo pipefail

months="${1:-6}"
provider="${EXCHANGE_RATE_SOURCE:-ECB}"
base_url="${EXCHANGE_RATE_BASE_URL:-https://api.frankfurter.dev}"
currencies=(JPY USD EUR CNY)

if ! [[ "$months" =~ ^[1-9][0-9]*$ ]]; then
  echo "개월 수는 1 이상의 정수여야 합니다: $months" >&2
  exit 2
fi

to="$(TZ=Asia/Seoul date +%F)"
from="$(TZ=Asia/Seoul date -v-"${months}"m +%F 2>/dev/null || TZ=Asia/Seoul date -d "-${months} months" +%F)"
provider_path="$(printf '%s' "$provider" | tr '[:upper:]' '[:lower:]')"

echo "BEGIN;"
for currency in "${currencies[@]}"; do
  rows="$(curl -fsS --max-time 30 \
    "$base_url/v2/providers/$provider_path/rates?base=$currency&quotes=KRW&from=$from&to=$to" |
    jq -r --arg provider "$provider" --arg q "'" \
      '.[] | "(\($q)\($provider)\($q), \($q)\(.base)\($q), \($q)\(.date)\($q), \(.rate), now())"')"
  if [[ -z "$rows" ]]; then
    echo "$currency의 환율을 받지 못했습니다." >&2
    exit 1
  fi
  echo "INSERT INTO reference_exchange_rate (provider, currency, base_date, rate, created_at) VALUES"
  echo "$rows" | sed '$!s/$/,/'
  echo "ON CONFLICT (provider, currency, base_date) DO NOTHING;"
done
echo "COMMIT;"
