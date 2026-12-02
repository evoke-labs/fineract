#!/usr/bin/env bash
# Turns the variables of a secrets-manager env (ENV_SLUG, default fineract-live; JSON from fetch-env.sh) into the Secret
# manifest fused/fineract-env, written to $OUT (0600). Prints key names only.
#   ENV_JSON  required: the file fetch-env.sh wrote
#   OUT       required: path of the manifest to write
#   GITHUB_ENV  when set, ENV_SHA is exported for the pod-template annotation
# Docs: deploy/k3s/orel/README.md. Never `set -x` here.
set -euo pipefail

: "${ENV_JSON:?}" "${OUT:?}"
SECRET_NAME=${SECRET_NAME:-fineract-env}

# The startup command (canary-deploy.sh) expands these; Fineract cannot start without them.
# EVOKE_SQL_TENANT_* point the tenant connections at the Orel DB instead of the hosts stored in the
# tenants table, so they are required too.
REQUIRED=(
  SQL_HOST SQL_PORT SQL_USER SQL_PASS JAVA_OPTS
  EVOKE_SQL_TENANT_HOST_OVERRIDE EVOKE_SQL_TENANT_PORT_OVERRIDE
  EVOKE_SQL_TENANT_USERNAME_OVERRIDE EVOKE_SQL_TENANT_PASSWORD_OVERRIDE
)

missing=()
for k in "${REQUIRED[@]}"; do
  jq -e --arg k "$k" '.[$k] // "" | tostring | length > 0' "$ENV_JSON" >/dev/null || missing+=("$k")
done
if ((${#missing[@]})); then
  echo "::error::secrets-manager env is missing or has empty: ${missing[*]}"
  exit 1
fi
# Keys must be valid env var names, or the kubelet silently skips them.
bad=$(jq -r 'keys[] | select(test("^[A-Za-z_][A-Za-z0-9_]*$") | not)' "$ENV_JSON")
[[ -z $bad ]] || { echo "::error::invalid env var names in secrets-manager env: $bad"; exit 1; }

echo "Keys: $(jq -r 'keys | join(" ")' "$ENV_JSON")"

umask 077
jq --arg name "$SECRET_NAME" --arg source "secrets-manager ${ENV_SLUG:-fineract-live}" '{
  apiVersion: "v1",
  kind: "Secret",
  type: "Opaque",
  metadata: {
    name: $name,
    namespace: "fused",
    labels: { app: "fineract", "app.kubernetes.io/managed-by": "gha-fineract-deploy" },
    annotations: { "evoke.io/source": $source }
  },
  stringData: map_values(tostring)
}' "$ENV_JSON" >"$OUT"

# Changes whenever any key or value changes; written into the pod template so an env-only change
# rolls the pods too.
ENV_SHA=$(jq -cS . "$ENV_JSON" | sha256sum | cut -c1-16)
echo "env sha: $ENV_SHA"
if [[ -n ${GITHUB_ENV:-} ]]; then echo "ENV_SHA=$ENV_SHA" >>"$GITHUB_ENV"; fi
