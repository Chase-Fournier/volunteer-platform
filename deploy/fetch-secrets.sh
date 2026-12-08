#!/usr/bin/env bash
set -euo pipefail

item="${1:?usage: fetch-secrets.sh \"<vault item name>\" <output file>}"
out="${2:?usage: fetch-secrets.sh \"<vault item name>\" <output file>}"

command -v bw >/dev/null || { echo "Install the Bitwarden CLI (bw) first." >&2; exit 1; }
command -v jq >/dev/null || { echo "Install jq first." >&2; exit 1; }
[[ -n "${BW_SESSION:-}" ]] || { echo 'Unlock the vault first: export BW_SESSION="$(bw unlock --raw)"' >&2; exit 1; }

bw sync >/dev/null
umask 077
bw get item "$item" | jq -r '.fields // [] | .[] | "\(.name)=\(.value | @json)"' > "$out"
echo "Wrote $(wc -l < "$out") variables from \"$item\" to $out"
