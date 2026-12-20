# One Fineract for several companies

Fineract picks the database of a request by its header `Fineract-Platform-TenantId`, from the list in the
database that `fineract.datasource.*` names (tables `tenants` and `tenant_server_connections`). Our fork used to
overrule that list with settings of the process, which are one company's. This page says how both work now.

## The setting

| `EVOKE_ENV_TENANT` | The process serves | Company settings in the environment |
|---|---|---|
| not set | one company, exactly as before | are used for every tenant |
| `default` (or another tenant's identifier) | several | are used for that tenant only |
| `none` | several | are used for nobody |

Company settings are `EVOKE_SQL_TENANT_{HOST,PORT,DB_NAME,USERNAME,PASSWORD}_OVERRIDE`, `EVOKE_VITESS_REPLICA_MODE`,
`FUSED_S3_ENDPOINT`, `FUSED_S3_REGION` and the FLI image resizer. Every other tenant gets its values from its own rows:

| What | Where |
|---|---|
| database and login | `tenant_server_connections` |
| storage, and its address `s3_endpoint`, `s3_region` | `c_external_service_properties` in its database |
| the login of the storage | the same rows; a company without one there uses the login that the app has for all, `EVOKE_SHARED_S3_ACCESS_KEY` and `EVOKE_SHARED_S3_SECRET_KEY` |
| report files (`.prpt`) | `~/.mifosx/tenants/<identifier>/pentahoReports`; the environment's tenant keeps `~/.mifosx/pentahoReports` |
| files kept on disk | `~/.fineract/tenants/<identifier>` |
| rounding, time zone, configuration | its own rows; rounding and configuration are kept after the first reading |

With the setting:

- The external service S3 is set for a company, not by it: its settings page does not change it and does not show the login.
- The list itself is reached with `fineract.datasource.*` (the `SQL_*` variables of the image) and not with the
  overrides. It holds every company's database password, so give it a database and a login of its own.
- The header must be exactly the identifier. `ACME` or an unknown name gets 400.
- A thread that has no tenant gets an error, never a company's database.

Only the `basicauth` profile is ready for several companies. The `oauth` filter does not clear a request.

**First the setting, then the second company.** A process without the setting serves every company from its own
environment, and at its start writes that database and login into every row of the list. So the table
`several_companies`, which is made with the second company, marks a list: a process without the setting does
not start on it. To go back to one company, take the other rows out and drop that table.

## Adding, suspending, moving

- **Add:** put its two rows in the list. A serving process notices within a minute. Migrations run when a process
  starts, so the new database must have them all already, and a process with the scheduler has to be restarted before
  the new company's jobs run.
- **Suspend:** take its row out of `tenants`. Within a minute its requests get 400, like those of an unknown company.
- **Move to another database or login:** change its `tenant_server_connections` row. Within a minute new requests go
  there. What is already running finishes on the old one, which closes a minute later. If the other database has another
  rounding or configuration, restart.
- The list is read again after 60 seconds. If it cannot be read, the companies known so far are still served.
- A company whose database cannot be reached is logged and does not stop the others, at the start or later.

## Rules for new code

1. Nothing of a company in a `static` field, or in a field of a Spring bean. Both are shared by all requests. Take the
   tenant from `ThreadLocalContextUtil` each time, or keep values by tenant identifier. `SharedStateTest` lists every
   such field that changes while the process runs, and fails on a new one.
2. Do not read a company's setting with `System.getenv`. Use `TenantEnv.process().get(name, tenant)`; it is null when the
   setting is another company's.
3. Do not read `schemaServer`, `schemaUsername` or `schemaPassword` from a connection. `TenantDatabase.of(tenant)` is the
   only place that knows the overrides.
4. A file name holds the tenant: `TenantFolders`.
5. Work in another thread sets the tenant first and clears it afterwards.

`SharedProcess` (in the tests) runs a piece of code as a shared process would.

## What a shared deployment needs

- `EVOKE_ENV_TENANT=default`, and `SQL_*` right by themselves: the overrides no longer apply to the list.
- The line `%X{tenant}%msg` in the `logback.xml` that the image uses, so that the log names the company.
- For each company, the user `system` in its database, which runs the jobs, and the company's number in `job.job_key`.
- If a company gets pods of its own: the same image with `EVOKE_ENV_TENANT=none` and a route for its header. They see
  the whole list, so they also migrate every database at their start, and they must run without the scheduler
  (`-DEvokeDisableScheduler=true`) or they take part in every company's jobs.
- For each company that prints Pentaho reports, its own files in `~/.mifosx/tenants/<identifier>/pentahoReports`.
