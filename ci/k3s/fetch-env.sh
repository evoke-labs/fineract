#!/usr/bin/env bash
# Fetches one secrets-manager env (e.g. fineract-live) and writes its `variables` object to
# $OUT as JSON. On GitHub Actions it masks every value in the log first.
# Docs: deploy/k3s/orel/README.md
# Same script as fused-backend ci/k3s/orel/fetch-env.sh and fused-frontend ci/k3s/fetch-env.sh.
# Usage: SECRETS_MANAGER_API_KEY=... ENV_SLUG=fineract-live OUT=env.json ci/k3s/fetch-env.sh
# Never add `set -x`: it would print the API key.
set -euo pipefail

: "${SECRETS_MANAGER_API_KEY:?}" "${ENV_SLUG:?}" "${OUT:?}"
SECRETS_MANAGER_URL=${SECRETS_MANAGER_URL:-https://secrets-manager.evokelabs.io:8443/api/v1/env}
CURL=${CURL:-curl}

log() { printf '[%s] %s\n' "$(date -u +%H:%M:%S)" "$*"; }
die() {
  log "ERROR: $*" >&2
  exit 1
}

[[ $ENV_SLUG =~ ^[a-z0-9-]+$ ]] || die "ENV_SLUG must be lowercase letters, digits and dashes"

umask 077
body=$(mktemp)
trap 'rm -f "$body"' EXIT

# The key reaches curl as a config file on stdin: never in argv, never in a URL in the log.
key=${SECRETS_MANAGER_API_KEY//\\/\\\\}
key=${key//\"/\\\"}
log "fetching secrets-manager env $ENV_SLUG"
printf 'url = "%s/%s"\nget\ndata-urlencode = "api_key=%s"\n' "$SECRETS_MANAGER_URL" "$ENV_SLUG" "$key" |
  "$CURL" --config - --silent --show-error --fail --max-time 30 --retry 2 --output "$body" ||
  die "secrets-manager request for $ENV_SLUG failed"

jq -e '.variables | type == "object" and length > 0' "$body" >/dev/null 2>&1 ||
  die "secrets-manager response for $ENV_SLUG has no non-empty .variables object"

if [[ -n ${GITHUB_ACTIONS:-} ]]; then
  # Mask each value (each line of a multi-line one) as it will appear, non-strings as their JSON.
  # Values under 6 characters are ports, flags and DB numbers; masking "1" or "true" would
  # garble the whole log.
  jq -r '.variables[] | if type == "string" then . else tojson end | split("\n")[]
    | select(length >= 6) | gsub("%"; "%25") | gsub("\r"; "%0D") | "::add-mask::" + .' "$body"
fi
jq '.variables' "$body" >"$OUT"
log "got $(jq length "$OUT") variables from $ENV_SLUG"
