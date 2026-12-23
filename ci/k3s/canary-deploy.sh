#!/usr/bin/env bash
# Canary deploy of Fineract to the Orel k3s cluster (namespace fused). Design: deploy/k3s/orel/README.md
#
#   preflight -> Secret fineract-env -> canary (1 pod) -> bake -> promote deploy/fineract -> health
#   -> delete canary -> scheduler pod.  Any failure before promote: delete the canary, stable is untouched.
#
# deploy/fineract-jobs (deploy/k3s/orel/fineract-jobs.yaml) is the only pod that runs Fineract's Quartz jobs
# (the web pods have -DEvokeDisableScheduler). It gets no traffic (label app=fineract-jobs), so it simply
# follows stable to the new image and env after the promote. Skipped when it does not exist.
#
# The canary pod carries the label app=fineract, so the existing Service fineract (and therefore the
# orel-fr.fused.lk route) sends it a share of real traffic (1 of 3 pods) with no routing change. Its
# Deployment selects app=fineract,track=canary, so deploy/fineract never adopts it.
#
# Fineract runs tenant Flyway at startup, so the canary is also the migration step: if a migration
# fails, the run stops before stable is touched and prints the recovery steps (a failed
# schema_version row stops pods on ANY image from starting, see README).
#
# DRY_RUN=1 changes nothing: it reads the live objects and sends every write (Secret, canary,
# promote patch) as a server-side dry run.
set -euo pipefail

: "${IMAGE:?}" "${ENV_SHA:?}" "${SECRET_MANIFEST:?}"
DRY_RUN=${DRY_RUN:-}
NAMESPACE=${NAMESPACE:-fused}
APP=fineract
CONTAINER=fineract
CANARY=fineract-canary
JOBS=fineract-jobs
SECRET_NAME=fineract-env
PULL_SECRET=${PULL_SECRET:-ghcr-pull}
BAKE_SECONDS=${BAKE_SECONDS:-300}
CHECK_INTERVAL=${CHECK_INTERVAL:-30}
START_TIMEOUT=${START_TIMEOUT:-1200} # Flyway on a big tenant can take a while
ROLLOUT_TIMEOUT=${ROLLOUT_TIMEOUT:-15m}
KUBECTL=${KUBECTL:-kubectl}
REVISION=${GITHUB_SHA:-unknown}
HEALTH_PATH='/fineract-provider/api/v1/evoke/health?tenantIdentifier=default'
# Real failures only. Flyway 2.1 with outOfOrder=true logs "outOfOrder mode is active. Migration of schema ...
# may not be reproducible" and "No failed migration detected" on every healthy start, so those must not match.
FLYWAY_RE='FlywayException|Migration of schema .* failed|contains a failed (future )?migration|Skipping schema upgrade for tenant'
OOM_RE='OutOfMemoryError'
# exec: the JVM becomes PID 1 and gets SIGTERM directly. Same flags as the hand-made command it
# replaces; the rest (heap, GC, -D flags) comes from JAVA_OPTS in secrets-manager.
# shellcheck disable=SC2016 # expanded by sh -c inside the pod, not here
# Heap dumps (deploy/k3s/orel/README.md): each JVM writes its own file, named after its pod and start time, so
# pods that share a node folder never collide and a dump is never refused because the file is there; each
# start keeps the newest two in the folder. The -XX:HeapDumpPath given last wins over the one in JAVA_OPTS.
# shellcheck disable=SC2016 # expanded by sh -c inside the pod, not here
KEEP_TWO_DUMPS='n=0; for f in $(ls -t /heapdumps/*.hprof 2>/dev/null); do n=$((n+1)); if [ "$n" -gt 2 ]; then rm -f "$f"; fi; done; '
# shellcheck disable=SC2016 # expanded by sh -c inside the pod, not here
DUMP_TO='-XX:HeapDumpPath=/heapdumps/fineract-${HOSTNAME}-$(date +%Y%m%d-%H%M%S).hprof'
# shellcheck disable=SC2016 # expanded by sh -c inside the pod, not here
DS_FLAGS='-Dfineract.datasource.port=$SQL_PORT -Dfineract.datasource.host=$SQL_HOST -Dfineract.datasource.username=$SQL_USER -Dfineract.datasource.password=$SQL_PASS'
JAVA_CMD="${KEEP_TWO_DUMPS}exec java \$JAVA_OPTS $DUMP_TO $DS_FLAGS -jar fineract-provider.jar"
# The scheduler pod: the same, without -DEvokeDisableScheduler (the web pods have it in JAVA_OPTS).
JOBS_CMD="${KEEP_TWO_DUMPS}JAVA_OPTS=\$(echo \"\$JAVA_OPTS\" | sed 's/-DEvokeDisableScheduler[^ ]*//g'); exec java \$JAVA_OPTS $DUMP_TO $DS_FLAGS -jar fineract-provider.jar"

for var in BAKE_SECONDS CHECK_INTERVAL START_TIMEOUT; do
  [[ ${!var} =~ ^[0-9]+$ ]] || { echo "::error::$var must be a non-negative integer" >&2; exit 2; }
done

k() { "$KUBECTL" -n "$NAMESPACE" "$@"; }
DRY=()
[[ $DRY_RUN == 1 ]] && DRY=(--dry-run=server)
log() { echo "==> [$(date -u +%H:%M:%S)] $*"; }

TIMINGS=""
mark() { TIMINGS+="$1 at ${SECONDS}s; "; }
summary() {
  [[ -n ${GITHUB_STEP_SUMMARY:-} ]] || return 0
  {
    echo "### Fineract canary deploy"
    echo
    echo "| | |"
    echo "|---|---|"
    echo "| Image | \`$IMAGE\` |"
    echo "| Commit | \`$REVISION\` |"
    echo "| Env sha | \`$ENV_SHA\` |"
    echo "| Result | $1 |"
    echo "| Canary | 1 pod in Service $APP for ${BAKE_SECONDS}s |"
    echo "| Timings | ${TIMINGS:-n/a} |"
    echo "| Total | ${SECONDS}s |"
  } >>"$GITHUB_STEP_SUMMARY"
}

flyway_help() {
  cat <<'EOF'
::error::Fineract Flyway migration FAILED in the canary.
---- what to do (see deploy/k3s/orel/README.md) ----
  Flyway 2.1 refuses to start while schema_version holds a row with success = 0, so pods on ANY image,
  the running stable ones included, will not start again until that row is removed. The running stable
  pods keep serving; do NOT restart them. This pipeline never modifies the database.
  1. On the tenant schema (primary), find the row:
       SELECT installed_rank, version, script, success, installed_on FROM schema_version WHERE success = 0;
  2. Check which objects of sql/migrations/core_db/V<version>__*.sql exist (MySQL DDL is not
     transactional, it may be half applied); drop them or finish the migration by hand.
  3. DELETE FROM schema_version WHERE success = 0 AND version = '<version>';
  4. Fix the migration, push again.
EOF
}

canary_logs() { k logs -l "app=$APP,track=canary" -c "$CONTAINER" --tail=2000 2>/dev/null || true; }

diagnostics() {
  echo "::group::$CANARY pod logs (ERROR / Flyway lines)"
  canary_logs | grep -E "ERROR|[Ff]lyway|[Mm]igrat|$OOM_RE" | tail -n 80 || true
  echo "::endgroup::"
  echo "::group::$CANARY pods and events"
  k get pods -l "app=$APP,track=canary" -o wide || true
  k get events --sort-by=.lastTimestamp | grep -F "$CANARY" | tail -n 30 || true
  echo "::endgroup::"
}

rollback() {
  trap - EXIT INT TERM
  set +e
  echo "::error::Rolling back the Fineract canary: $1"
  diagnostics
  if canary_logs | grep -Eq "$FLYWAY_RE"; then flyway_help; fi
  # Deleting the canary removes its pod from Service fineract; stable keeps all traffic.
  k delete deployment "$CANARY" --ignore-not-found --wait=false
  summary "rolled back: $1"
  exit 1
}

# --- 1. Preflight (read-only) -------------------------------------------------------------------
stable_json=$(k get deployment "$APP" -o json)
idx=$(jq --arg c "$CONTAINER" '.spec.template.spec.containers | map(.name) | index($c) // empty' <<<"$stable_json")
[[ -n $idx ]] || { echo "::error::container $CONTAINER not found in deployment/$APP" >&2; exit 1; }
current_image=$(jq -r --argjson i "$idx" '.spec.template.spec.containers[$i].image' <<<"$stable_json")
current_sha=$(jq -r '.spec.template.metadata.annotations["evoke.io/env-sha"] // ""' <<<"$stable_json")
log "stable deployment/$APP runs $current_image (env sha ${current_sha:-none: hand-made env})"
log "deploying $IMAGE (env sha $ENV_SHA)"

# Never start a canary next to a broken stable: a crash-looping stable may mean a failed migration.
read -r want avail <<<"$(jq -r '"\(.spec.replicas // 0) \(.status.availableReplicas // 0)"' <<<"$stable_json")"
crashing=$(k get pods -l "app=$APP" -o json |
  jq -r '[.items[] | select(.metadata.labels.track != "canary") | .status.containerStatuses[]?
          | select(.state.waiting.reason == "CrashLoopBackOff")] | length')
if ((avail < want || crashing > 0)); then
  echo "::error::deployment/$APP is degraded ($avail/$want available, $crashing crash-looping); fix it before deploying" >&2
  [[ $DRY_RUN == 1 ]] || exit 1
fi

setup_missing=0
require() {
  k get "$1" -o name >/dev/null && return 0
  echo "::error::$1 not found or not readable (one-time setup, deploy/k3s/orel/README.md)" >&2
  [[ $DRY_RUN == 1 ]] || exit 1
  setup_missing=1
}
# The canary health check goes through this Service (selector app=fineract,track=canary).
require "service/$CANARY"

new_container() {
  jq -c --argjson i "$idx" --arg image "$IMAGE" --arg secret "$SECRET_NAME" --arg cmd "$JAVA_CMD" '
    .spec.template.spec.containers[$i]
    | .image = $image
    | del(.env)
    | .envFrom = [{secretRef: {name: $secret}}]
    | .command = ["sh", "-c"]
    | .args = [$cmd]
  ' <<<"$stable_json"
}
template_annotations() {
  jq -c --arg sha "$ENV_SHA" --arg rev "$REVISION" '
    (.spec.template.metadata.annotations // {}) + {"evoke.io/env-sha": $sha, "evoke.io/revision": $rev}
  ' <<<"$stable_json"
}
pull_secrets() {
  jq -c --arg s "$PULL_SECRET" '(.spec.template.spec.imagePullSecrets // []) + [{name: $s}] | unique_by(.name)' <<<"$stable_json"
}

canary_manifest() {
  jq --arg canary "$CANARY" --argjson i "$idx" --argjson c "$(new_container)" \
    --argjson ann "$(template_annotations)" --argjson ps "$(pull_secrets)" '
    del(.status, .metadata.uid, .metadata.resourceVersion, .metadata.creationTimestamp,
        .metadata.managedFields, .metadata.generation, .metadata.annotations)
    | .metadata.name = $canary
    | .metadata.labels = {app: "fineract", track: "canary", "app.kubernetes.io/managed-by": "gha-fineract-deploy"}
    | .spec.replicas = 1
    | .spec.selector = {matchLabels: {app: "fineract", track: "canary"}}
    | .spec.template.metadata.labels = {app: "fineract", track: "canary"}
    | .spec.template.metadata.annotations = $ann
    | .spec.template.spec.containers[$i] = $c
    | .spec.template.spec.imagePullSecrets = $ps
  ' <<<"$stable_json"
}

# One pod per node, hard: both pods on one node meant a single node failure took Fineract down
# (2026-12-02). Counts the canary too (same app label). nodeTaintsPolicy Honor leaves a down or cordoned
# node (NoSchedule/NoExecute taints) out of the count, so the pods can still be rescheduled onto the
# remaining node; nodeAffinityPolicy Honor counts only the nodes the Deployment's nodeAffinity allows.
SPREAD='[{"maxSkew":1,"topologyKey":"kubernetes.io/hostname","whenUnsatisfiable":"DoNotSchedule","labelSelector":{"matchLabels":{"app":"fineract"}},"nodeAffinityPolicy":"Honor","nodeTaintsPolicy":"Honor"}]'

promote_patch() {
  jq -nc --argjson i "$idx" --arg name "$CONTAINER" --argjson c "$(new_container)" \
    --argjson ann "$(template_annotations)" --argjson ps "$(pull_secrets)" \
    --argjson spread "$SPREAD" --arg cause "gha-fineract-deploy $REVISION $IMAGE" '[
      {op: "test", path: "/spec/template/spec/containers/\($i)/name", value: $name},
      {op: "replace", path: "/spec/template/spec/containers/\($i)", value: $c},
      {op: "add", path: "/spec/template/metadata/annotations", value: $ann},
      {op: "add", path: "/spec/template/spec/imagePullSecrets", value: $ps},
      {op: "add", path: "/spec/template/spec/topologySpreadConstraints", value: $spread},
      {op: "add", path: "/metadata/annotations/kubernetes.io~1change-cause", value: $cause}
    ]'
}

# The scheduler pod keeps its labels; the image, the env-sha/revision annotations (restart on a Secret
# change), its command (JOBS_CMD) and its heap dump folder follow each release, so its manifest
# (deploy/k3s/orel/fineract-jobs.yaml) is never applied again after the first setup.
jobs_exists() { [[ -n $(k get deployment "$JOBS" --ignore-not-found -o name) ]]; }
jobs_patch() {
  jq -nc --arg name "$CONTAINER" --arg image "$IMAGE" --arg sha "$ENV_SHA" --arg rev "$REVISION" \
    --arg cmd "$JOBS_CMD" --arg cause "gha-fineract-deploy $REVISION $IMAGE" '[
      {op: "test", path: "/spec/template/spec/containers/0/name", value: $name},
      {op: "replace", path: "/spec/template/spec/containers/0/image", value: $image},
      {op: "add", path: "/spec/template/spec/containers/0/command", value: ["sh", "-c"]},
      {op: "add", path: "/spec/template/spec/containers/0/args", value: [$cmd]},
      {op: "add", path: "/spec/template/spec/containers/0/volumeMounts", value: [{name: "heapdumps", mountPath: "/heapdumps"}]},
      {op: "add", path: "/spec/template/spec/volumes", value: [{name: "heapdumps", hostPath: {path: "/var/lib/fineract-heapdumps-jobs", type: "DirectoryOrCreate"}}]},
      {op: "add", path: "/spec/template/metadata/annotations", value: {"evoke.io/env-sha": $sha, "evoke.io/revision": $rev}},
      {op: "add", path: "/metadata/annotations/kubernetes.io~1change-cause", value: $cause}
    ]'
}

# --- Dry run: validate every write server-side, persist nothing ---------------------------------
if [[ $DRY_RUN == 1 ]]; then
  k apply "${DRY[@]}" -f - <"$SECRET_MANIFEST" >/dev/null
  log "DRY RUN: Secret $SECRET_NAME accepted"
  [[ $current_image == "$IMAGE" && $current_sha == "$ENV_SHA" ]] &&
    log "DRY RUN: stable already runs this image and env; a deploy would be a no-op"
  [[ -n $(k get deployment "$CANARY" --ignore-not-found -o name) ]] &&
    log "DRY RUN: leftover $CANARY exists; a deploy would delete it first"
  canary_manifest | k apply "${DRY[@]}" -f - >/dev/null
  log "DRY RUN: canary deployment/$CANARY accepted"
  k patch deployment "$APP" "${DRY[@]}" --type=json -p "$(promote_patch)" >/dev/null
  log "DRY RUN: promote patch on deployment/$APP accepted"
  if jobs_exists; then
    k patch deployment "$JOBS" "${DRY[@]}" --type=json -p "$(jobs_patch)" >/dev/null
    log "DRY RUN: image, command and heap dump patch on deployment/$JOBS accepted"
  else
    log "DRY RUN: deployment/$JOBS not found; the scheduler step would be skipped"
  fi
  if ((setup_missing)); then
    summary "dry run failed: one-time setup missing (nothing changed)"
    echo "::error::DRY RUN: one-time setup is missing (see errors above); nothing was changed" >&2
    exit 1
  fi
  summary "dry run passed (nothing changed)"
  log "DRY RUN passed; nothing was changed"
  exit 0
fi

# --- 2. Env Secret ----------------------------------------------------------------------------------
k apply -f - <"$SECRET_MANIFEST"

if [[ -n $(k get deployment "$CANARY" --ignore-not-found -o name) ]]; then
  log "leftover $CANARY found; deleting it"
  k delete deployment "$CANARY" --ignore-not-found --wait=true
fi
if [[ $current_image == "$IMAGE" && $current_sha == "$ENV_SHA" ]]; then
  log "deployment/$APP already runs $IMAGE with env $ENV_SHA; nothing to do"
  summary "skipped: already running this image and env"
  exit 0
fi

trap 'rollback "a step failed (exit status $?)"' EXIT
trap 'rollback "interrupted"' INT TERM

# --- 3. Canary: starts, runs Flyway, joins Service fineract once Ready ------------------------------
canary_manifest | k apply -f -
start=$SECONDS
while :; do
  sleep 10 & wait $!
  logs=$(canary_logs)
  if grep -Eq "$FLYWAY_RE" <<<"$logs"; then
    grep -E "$FLYWAY_RE" <<<"$logs" | head -n 5 | cut -c1-400
    rollback "Flyway error in the canary log"
  fi
  grep -Eq "$OOM_RE" <<<"$logs" && rollback "OutOfMemoryError in the canary log"
  pods=$(k get pods -l "app=$APP,track=canary" -o json)
  waiting=$(jq -r '[.items[].status.containerStatuses[]?.state.waiting.reason // empty] | join(",")' <<<"$pods")
  if [[ $waiting =~ (ImagePullBackOff|ErrImagePull|CrashLoopBackOff|CreateContainerConfigError|InvalidImageName) ]]; then
    rollback "canary cannot start ($waiting)"
  fi
  ready=$(jq '[.items[].status.containerStatuses[]? | select(.ready)] | length' <<<"$pods")
  if ((ready >= 1)) && k get --raw "/api/v1/namespaces/$NAMESPACE/services/https:$CANARY:https/proxy$HEALTH_PATH" >/dev/null 2>&1; then
    break
  fi
  ((SECONDS - start < START_TIMEOUT)) || rollback "canary not healthy after ${START_TIMEOUT}s"
  log "  canary starting (${waiting:-running}), $((SECONDS - start))s"
done
mark "canary healthy (taking traffic)"
log "canary healthy after $((SECONDS - start))s; it now serves part of the orel-fr traffic"

# --- 4. Bake --------------------------------------------------------------------------------------
restarts() { k get pods -l "app=$APP,track=canary" -o json | jq '[.items[].status.containerStatuses[]?.restartCount] | add // 0'; }
restarts_start=$(restarts)
health_fails=0
bake_start=$SECONDS
while ((SECONDS - bake_start < BAKE_SECONDS)); do
  sleep "$CHECK_INTERVAL" & wait $!
  available=$(k get deployment "$CANARY" -o json | jq '.status.availableReplicas // 0')
  ((available == 1)) || rollback "canary is not available"
  r=$(restarts)
  ((r <= restarts_start)) || rollback "canary restarted ($restarts_start -> $r)"
  canary_logs | grep -Eq "$OOM_RE" && rollback "OutOfMemoryError in the canary log"
  if k get --raw "/api/v1/namespaces/$NAMESPACE/services/https:$CANARY:https/proxy$HEALTH_PATH" >/dev/null 2>&1; then
    health_fails=0
  else
    health_fails=$((health_fails + 1))
    echo "::warning::canary health check failed ($health_fails in a row)"
    ((health_fails < 2)) || rollback "canary health check failed twice in a row"
  fi
  log "canary healthy, $((SECONDS - bake_start))/${BAKE_SECONDS}s baked"
done
mark "bake done"

# --- 5. Promote (rolling, maxSurge 1 / maxUnavailable 0 on deploy/fineract) -----------------------
log "promoting $IMAGE to deployment/$APP"
k patch deployment "$APP" --type=json -p "$(promote_patch)"
if ! k rollout status "deployment/$APP" --timeout="$ROLLOUT_TIMEOUT"; then
  k rollout undo "deployment/$APP" || echo "::error::kubectl rollout undo deployment/$APP failed"
  rollback "stable rollout failed; deployment/$APP rolled back to its previous revision"
fi
k get --raw "/api/v1/namespaces/$NAMESPACE/services/https:$APP:https/proxy$HEALTH_PATH" >/dev/null ||
  echo "::warning::stable health check through Service $APP failed right after the rollout"
mark "stable promoted"

trap - EXIT INT TERM
k delete deployment "$CANARY" --ignore-not-found --wait=false
log "promoted $IMAGE; canary deleted"

# --- 6. Scheduler pod (Recreate: never two schedulers, so jobs pause for the ~20 s restart) --------
if jobs_exists; then
  log "moving deployment/$JOBS to $IMAGE"
  k patch deployment "$JOBS" --type=json -p "$(jobs_patch)"
  if ! k rollout status "deployment/$JOBS" --timeout="$ROLLOUT_TIMEOUT"; then
    k rollout undo "deployment/$JOBS" || echo "::error::kubectl rollout undo deployment/$JOBS failed"
    echo "::error::deployment/$JOBS did not become ready on $IMAGE and was rolled back; Fineract jobs run the previous image until fixed" >&2
    summary "promoted, but scheduler pod $JOBS failed and was rolled back"
    exit 1
  fi
  mark "scheduler updated"
else
  echo "::warning::deployment/$JOBS not found: no pod runs Fineract's scheduled jobs (deploy/k3s/orel/fineract-jobs.yaml)"
fi
summary "promoted"
