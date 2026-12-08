#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
extra=""; sign="--portal.sandbox-e2e.sign-locally=true"; fixture=deploy/sandbox/sandbox-fixture.yml; files=()
while [[ $# -gt 0 ]]; do
  case "$1" in
    --keep) extra="$extra --portal.sandbox-e2e.keep=true" ;;
    --sign) extra="$extra --portal.sandbox-e2e.wait-for-signature=PT15M"; sign="" ;;
    --fixture) fixture="$2"; shift ;;
    -*) echo "unknown option $1" >&2; exit 2 ;;
    *) files+=("$1") ;;
  esac
  shift
done
[[ ${#files[@]} -gt 0 ]] || files=(deploy/sandbox/sandbox.env)
env_file=$(mktemp --suffix=.env); trap 'rm -f "$env_file"' EXIT
cat "${files[@]}" > "$env_file"
docker compose -f deploy/sandbox/compose.yml up -d --wait >/dev/null 2>&1 || { echo "the local sandbox didn't start: run scripts/sandbox-setup.sh" >&2; exit 1; }

./gradlew bootRun -PenvFile="$env_file" --console=plain --args="--spring.profiles.active=sandbox-e2e \
  --portal.sandbox-e2e.reset-database=true '--portal.sandbox-e2e.fixture=$PWD/$fixture' \
  --spring.docker.compose.enabled=false \
  --spring.datasource.url=jdbc:postgresql://localhost:5437/portal \
  --spring.datasource.username=portal --spring.datasource.password=portal $sign $extra"
