# Fineract → Orel k3s (live) CI/CD

Workflow: `.github/workflows/deploy-orel-live.yml`. Scripts: `ci/k3s/`. Cluster setup: this folder.

```
push to fli-live
  └─ build:  ./build-jar.sh (Corretto 8, Gradle 3.0)  →  fineract-provider/scripts/Dockerfile.k3s-v1
             FROM the fixed v1 base (private ECR) + the new jar and logback.xml  →  ghcr.io/evoke-labs/fineract:fli-live-<sha7>
  └─ deploy: secrets-manager fineract-live → Secret fineract-env
             → fineract-canary (1 pod, label app=fineract: joins Service fineract, ~1/3 of orel-fr traffic)
             → canary healthy (Flyway done) → bake 300 s → promote deploy/fineract (rolling, maxSurge 1)
             → delete canary
```

- **Manual run:** Actions → *Deploy fli-live to Orel k3s* → Run workflow, `mode=dry-run` (default) builds without
  pushing and sends every cluster write as a server-side dry run. `mode=deploy` does a real deploy.
- **Safety switch:** a push deploys only when the repo variable `OREL_FINERACT_AUTO_DEPLOY` is `true`; otherwise
  it runs the dry run.
- **Only `fli-live` deploys.** The `k3s-orel` environment admits only that branch.
- **Deploy by digest.** The cluster runs exactly the image that was built; tags are for people.
- **No-op:** if deploy/fineract already runs that image with the same env sha, nothing changes.

## What the deploy does

1. **Preflight (read-only).** Stops if deploy/fineract is not fully available or has a crash-looping pod (that can
   mean a failed Flyway migration; see below).
2. **Secret `fineract-env`** is applied from secrets-manager `fineract-live` (values masked in the log). The pod
   template gets `evoke.io/env-sha`, so an env-only change in secrets-manager also rolls the pods (via a canary).
3. **Canary.** `fineract-canary` is cloned from deploy/fineract with the new image, `envFrom: fineract-env` and
   the command `exec java $JAVA_OPTS -XX:HeapDumpPath=<its own file> -Dfineract.datasource.*=$SQL_* -jar
   fineract-provider.jar`, after a prune of old heap dumps (see "Logs and heap dumps"). It is labelled
   `app=fineract,track=canary`: Service fineract (and so orel-fr.fused.lk) sends it real traffic as soon as it is
   Ready. Its Deployment selects `track=canary`, so deploy/fineract never adopts it.
   Fineract runs tenant Flyway at startup, so the canary is also the **migration step**.
4. **Bake** (`BAKE_SECONDS`, default 300; repo variable `OREL_FINERACT_BAKE_SECONDS`). Every 30 s: canary
   available, no restarts, no `OutOfMemoryError`, and the health URL
   `/fineract-provider/api/v1/evoke/health?tenantIdentifier=default` (https 8443, through Service
   `fineract-canary` and the API server proxy). Any failure deletes the canary; stable is untouched.
5. **Promote.** One JSON patch on deploy/fineract: container (image, env source, command), template annotations,
   pull secret, change-cause, and a hard one-pod-per-node spread (`DoNotSchedule`, `nodeTaintsPolicy: Honor`, so
   a down node does not block rescheduling). Rolling update (maxSurge 1 / maxUnavailable 0, as set on the Deployment). A failed
   rollout runs `kubectl rollout undo`.
6. The canary is deleted.
7. **Scheduler pod.** deploy/fineract-jobs gets the same image and env-sha, its command (`JOBS_CMD`: the web
   command without `-DEvokeDisableScheduler`) and its heap dump folder; it keeps its labels. The patch replaces the
   container's volume mounts and the pod's volumes as a whole, so a mount added there by hand is dropped. It
   restarts (`Recreate`, ~20 s with no scheduler). A failed rollout runs `kubectl rollout undo` and fails the
   run. Skipped, with a warning, if deploy/fineract-jobs does not exist.

## Scheduled jobs (deploy/fineract-jobs)

Fineract's Quartz jobs (table `job`, history `job_run_history`) run ONLY in deploy/fineract-jobs
([fineract-jobs.yaml](fineract-jobs.yaml)): the web pods start with `-DEvokeDisableScheduler` (in `JAVA_OPTS`), and
the jobs pod strips that flag at startup. Rules:
- exactly **one** replica, strategy `Recreate`: two schedulers would run every job twice (double penalties, interest);
- label `app=fineract-jobs`, never `app=fineract`, so Service fineract (orel-fr, NodePort 30201) sends it no requests;
- the same `hostAliases` as deploy/fineract (the tenant DB host `orel-gate.vtc.fused.lk` only resolves through them).

At startup Fineract builds fresh cron triggers and clears the misfire flags, so nothing runs at once and missed runs
are NOT caught up: each job waits for its next time. "Run job" in the admin UI still works from a web pod (it
starts a one-off scheduler there); changing a job's cron or active flag only takes effect after the jobs pod restarts.
Until 2026-12-04 no pod ran the scheduler on Orel (last run 2026-11-29 05:00 on the old servers).

The first promote also moves deploy/fineract from its hand-made env (literals + secret `fineract-db`) to
`envFrom: fineract-env`. Same 12 variables and the same JVM flags (`JAVA_OPTS`), checked on 2026-12-02.
Secret `fineract-db` is left in place (not CI-owned).

## Logs and heap dumps

- **Which company a line is for:** the image's `/app/logback.xml` is `fineract-provider/scripts/logback.k3s-v1.xml`
  (the v1 base image's own file, with `%X{tenant}`). A process that serves several companies (`EVOKE_ENV_TENANT` set)
  writes the request's tenant before the message, e.g. `- [default] {"startTime":...`; a process of one company
  leaves it empty.
- **Heap dumps:** `JAVA_OPTS` has `-XX:+HeapDumpOnOutOfMemoryError`. The web pods mount the node's
  `/var/lib/fineract-heapdumps` at `/heapdumps` (added to deploy/fineract by hand; the canary is cloned from it, and
  the promote patch leaves it), deploy/fineract-jobs its `/var/lib/fineract-heapdumps-jobs` (CI sets it with each
  release). The start command gives each JVM its own file, `fineract-<pod>-<start time>.hprof`
  (an `-XX:HeapDumpPath` after `$JAVA_OPTS` wins over the one in it), so pods sharing a folder never collide and a dump is
  never refused because the file is there. Each start first keeps the newest two `*.hprof` of the folder, so a folder
  holds at most three (~4 GB each at `-Xmx2560m`). Every `*.hprof` there counts: move a dump out to keep it.
- A dump holds what the process held: customers' data and logins. Read it on the node, or copy it only to a place
  as closed as the node, and delete it when done.

## If Flyway fails in the canary

The run stops before stable is touched and prints the steps. Flyway 2.1 refuses to start while `schema_version`
holds a row with `success = 0`, so pods on **any** image, the running stable ones included, will not start again
until that row is removed. **Do not restart the stable pods.** The pipeline never modifies the database.

1. Tenant schema, primary: `SELECT installed_rank, version, script, success, installed_on FROM schema_version WHERE success = 0;`
2. Check which objects of `sql/migrations/core_db/V<version>__*.sql` exist (MySQL DDL is not transactional);
   drop them or finish the migration by hand.
3. `DELETE FROM schema_version WHERE success = 0 AND version = '<version>';`
4. Fix the migration and push again.

## Rollback

- **During the canary:** automatic (canary deleted).
- **After promote:** run the workflow on the previous good commit, or by hand:
  `ssh k3s1 'kubectl -n fused rollout undo deploy/fineract'` (then check the health URL).
  A schema migration is not undone by either; old code must tolerate the new schema.

## One-time setup (cluster admin, not CI)

```bash
# RBAC for CI: SA gha-fineract-deployer + long-lived token, limited to fineract objects
ssh k3s1 'kubectl apply -f -' < deploy/k3s/orel/rbac.yaml
# health-check Service for the canary (selector app=fineract,track=canary, https 8443)
ssh k3s1 'kubectl apply -f -' < deploy/k3s/orel/fineract-canary-service.yaml
# scheduler-only pod, ONCE (CI then sets its image, command and heap dump folder; applying the file again
# would set the image back to the one in it: see its header)
ssh k3s1 'kubectl apply -f -' < deploy/k3s/orel/fineract-jobs.yaml
```

GitHub environment **`k3s-orel`** on evoke-labs/fineract (deployment branch `fli-live` only):

| Secret | What |
|---|---|
| `SECRETS_MANAGER_API_KEY` | secrets-manager API key for env `fineract-live` |
| `OREL_KUBECONFIG` | kubeconfig for SA `gha-fineract-deployer` (server `https://127.0.0.1:16443`, the tunnel) |
| `OREL_SSH_PRIVATE_KEY` | key for `gha-tunnel@fli-bastion` (permitopen k3s-0001/0002:6443 only) |
| `OREL_SSH_KNOWN_HOSTS` | fli-bastion host key |
| `ECR_PULL_AWS_ACCESS_KEY_ID`, `ECR_PULL_AWS_SECRET_ACCESS_KEY` | IAM user with ECR pull on `evoke-labs/fineract-backend` (base image) |

Optional variables: `FINERACT_BASE_IMAGE`, `OREL_FINERACT_BAKE_SECONDS`, `OREL_FINERACT_ENV_SLUG`,
`OREL_BASTION_HOST`, `OREL_K3S_API_NODES`, `OREL_KUBECTL_VERSION`.

The pull secret `ghcr-pull` must be able to read `ghcr.io/evoke-labs/fineract` (the package is created by the
first push and linked to this repo).

## Staging

Pushes to `fli-staging` run `.github/workflows/deploy-orel-staging.yml`: the same jar build, image
and `ci/k3s/canary-deploy.sh` as fli-live, against the single-node staging k3s on fli-stg-orel
(172.16.213.1, built 2026-12-02). A manual run takes `mode=dry-run|deploy`. There is no
auto-deploy switch: a push to fli-staging deploys.

| Setting | fli-live | fli-staging |
| --- | --- | --- |
| Workflow | `deploy-orel-live.yml` | `deploy-orel-staging.yml` |
| GitHub environment | `k3s-orel` | `k3s-orel-staging` (branch `fli-staging` only) |
| secrets-manager env | `fineract-live` | `fineract-staging` |
| Image tags | `fli-live-<sha7>` | `fli-staging-<sha7>` |
| k3s API path | runner → fli-bastion → k3s1/k3s2:6443 | runner → fli-bastion → fli-stg-orel:22 → 127.0.0.1:6443 |
| Canary bake | 300 s | 60 s (`STG_FINERACT_BAKE_SECONDS`) |
| Public URL | orel-fr.fused.lk | stg-fr.fused.lk |

Secrets in `k3s-orel-staging`: `SECRETS_MANAGER_API_KEY` (key for `fineract-staging`),
`ECR_PULL_AWS_ACCESS_KEY_ID` / `ECR_PULL_AWS_SECRET_ACCESS_KEY` (IAM user `fineract-ci-ecr-pull`,
its own access key), `STG_SSH_PRIVATE_KEY` (key `gha-fineract-staging-deploy`),
`STG_SSH_KNOWN_HOSTS` and `STG_KUBECONFIG` (SA `fused/gha-fineract-deployer` on the staging
cluster, server `https://127.0.0.1:16443`).

Staging differences in the env (`fineract-staging`): the tenant DB is the staging vtgate (single
PRIMARY tablet), so `EVOKE_VITESS_REPLICA_MODE=false` (`USE @replica` would find no tablet); the
tenants DB (`SQL_*`) is the staging MySQL directly; heap is smaller (one 15 GB node).
