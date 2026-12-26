# ADR 0018: pg_partman for `auth_event` partitioning (supersedes ADR 0017's self-managed partitions)

**Status:** Accepted
**Date:** 2026-06-09
**Authors:** Felix T.J. Dietrich
**Supersedes (partition sub-decision only):** [ADR 0017](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0017-replace-keycloak-with-spring-native-auth.md)
**Amended by:** [ADR 0038](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0038-postgresql-18-release-baseline.md)

## Context

ADR 0017 introduced `auth_event`, a monthly RANGE-partitioned audit log, and — to keep it running on
**stock Postgres with no extension** — managed its partitions with a bespoke Java bean
(`AuthEventPartitionManager`): a `@Scheduled` + ShedLock job plus a Liquibase `DO` block that
hand-created `auth_event_pYYYYMM` partitions (create-ahead) and `DROP`ped expired ones (12-month
retention), with an `auth_event_default` catch-all.

That was ~280 lines of bespoke DDL re-implementing what `pg_partman` — the de-facto OSS standard —
does. The "no extension" constraint held only because we did not control the Postgres image. We now
do: every environment can run a custom image.

## Decision

Adopt **pg_partman 5.x** for `auth_event`, and delete `AuthEventPartitionManager`.

- **Image.** One thin Debian image, `ghcr.io/ls1intum/hephaestus/postgres` (`docker/postgres/Dockerfile`,
  `postgres:17-bookworm` + pinned `postgresql-17-partman`), used identically in dev, preview, and prod.
  This also retires preview's inconsistent `postgres:17-alpine` (Alpine has no `pg_partman` package).
- **Postgres major: 17** (GA, supported to Nov 2029; preview already ran it). 18 is a separate, later
  decision — not bundled with "new extension + new image + manager deletion".
- **Definition.** Liquibase changeset `1780825201546-18` runs `partman.create_parent` on `auth_event`
  (monthly RANGE, `premake=2`) and sets `part_config` retention to 12 months with hard `DROP`.
- **Scheduling: in-app `CALL partman.run_maintenance_proc()`** from a ShedLock'd, server-role
  `@Scheduled` bean (`AuthEventPartitionMaintenance`) — **not** the `pg_partman_bgw` background worker
  and **not** `pg_cron`. This deliberately avoids `shared_preload_libraries`: the BGW must be preloaded
  *before* the first `CREATE EXTENSION` or maintenance silently never runs. Keeping maintenance as plain
  SQL in the app's own scheduler keeps the image "stock Postgres + one extension", reuses the proven
  scheduler pattern, and keeps maintenance observable in app logs.

## Consequences

- Partitions are now named `auth_event_pYYYYMMDD` (pg_partman's convention) and the default partition is
  partman-owned. The JPA-vs-DB drift gate already excludes `auth_event_default` / `auth_event_p\d+`;
  pg_partman's own objects live in the `partman` schema and are not in the diffed `public` schema, so no
  new exclusions are required. The ERD generator already filters partition children + non-`public`
  schemas, so the diagram is unchanged.
- Retention's `DROP TABLE` is DDL, so it is unaffected by `auth_event`'s `BEFORE UPDATE OR DELETE`
  immutability trigger (which only blocks row mutation).
- Greenfield: this lands in the unmerged ADR-0017 branch, so there is **no data to migrate** — the
  bespoke partitions/manager are simply replaced. Reversibility: `AuthEventPartitionManager` remains in
  git history, and a misbehaving partman still accepts writes via the default partition.

## Validated

Built the image locally; applied the full changelog via `liquibase:update`; confirmed the extension
loads, `create_parent` builds current+2 ahead with a default, an insert lands in a real monthly child
(not the default), and `run_maintenance_proc()` runs — all with no `shared_preload_libraries`.

## Confirmation

`ProductionSchemaContractIntegrationTest#shouldRecreateTheNewestAuthEventPartitionWhenMaintenanceRuns` fails when the in-app maintenance no longer creates partitions.
`AuthEventPartitionMaintenanceDatabaseTest` fails when a session in UTC leaves a gap between two months, or when a skipped maintenance raises no error.
Nothing checks that the image does not preload `pg_partman_bgw`. Review of `docker/postgres/` catches that.

## Update — 2026-09-17

Corrects § Decision "Image" and "Definition"; scheduling is as decided
(`core.database.AuthEventPartitionMaintenance` calls `partman.run_maintenance_proc()` from the
server role, and `docker/postgres/Dockerfile` sets no `shared_preload_libraries`).

- The image is `ghcr.io/hephaestus-build/postgres`, built from `postgres:18-bookworm` with
  `postgresql-18-partman` (`docker/postgres/Dockerfile`;
  [ADR 0038](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0038-postgresql-18-release-baseline.md)).
- The [v0.95.0 source](https://github.com/hephaestus-build/Hephaestus/tree/v0.95.0/docs/db/archive/v0.77.4/changelog) retains changeset `1780825201546-18-auth-event-partman` (`1780825201546_changelog.xml`); a fresh
  database registers `auth_event` with `partman.create_parent` (monthly, `p_premake := 2`,
  retention 12 months) in
  `server/application/src/main/resources/db/changelog/1.0.0/baseline.xml`.

## Update — 2026-10-25

The image now sets `shared_preload_libraries=pg_stat_statements` in its entrypoint
(`docker/postgres/size-from-memory.sh`), for statement statistics. The decision above stands: the
pg_partman background worker is still not preloaded, and maintenance stays in the app scheduler.

## Update — 2026-11-09

The server connects as `hephaestus_app`, which owns no table, and partition maintenance creates and drops tables.
`AuthEventPartitionMaintenance` therefore calls `public.maintain_auth_event_partitions()`.
This `SECURITY DEFINER` function belongs to `hephaestus_owner` and runs `partman.run_maintenance` for `public.auth_event` only.
Only `hephaestus_app` can execute it.
The scheduling decision above stands. [Database roles](../admin/kubernetes.mdx#database-roles) describes the roles.

## Update — 2026-12-10

The image is built from `postgres:18-trixie`, not `postgres:18-bookworm`.
Its OpenSSL 3.5 gives PostgreSQL the hybrid post-quantum group `X25519MLKEM768`, which OpenSSL 3.0 does not have.

## Update — 2026-12-23

pg_partman computes the limits of a month in the time zone of the session.
When it cannot maintain a table, it logs a warning and returns without an error.
`maintain_auth_event_partitions()` therefore sets `Europe/Berlin`, the zone of the server and of the existing months.
It raises an error when pg_partman did not complete the run.
The server counts each run as the privacy job `auth_event_retention`, which `HephaestusPrivacyJobFailing` watches.
