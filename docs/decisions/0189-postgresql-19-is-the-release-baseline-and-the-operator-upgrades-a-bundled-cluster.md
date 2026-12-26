# ADR 0189: PostgreSQL 19 is the release baseline, and the operator upgrades a bundled cluster

**Status:** Accepted
**Date:** 2026-12-18
**Authors:** Hephaestus maintainers
**Supersedes:** [ADR 0038](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0038-postgresql-18-release-baseline.md)

## Context

[ADR 0038](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0038-postgresql-18-release-baseline.md) made PostgreSQL 18 the only supported major version.
PostgreSQL 19.0 was released on 2026-11-19.
The [public contract](../admin/compatibility-policy.mdx#the-public-contract) makes the minimum PostgreSQL major version a runtime prerequisite.
From 1.0.0, raising it is a breaking change. Thus, the minimum of 1.0.0 stays the minimum for every 1.x release.

The data directories of two major versions are not binary compatible.
The official image keeps `PGDATA` at `/var/lib/postgresql/<major>/docker`, below the chart's volume mount.
Thus, a cluster of each major fits on the same volume, in its own directory.
Hosts that follow the default branch apply each merged commit by themselves.
A new image must therefore never move their cluster to a new major without the operator.
A one-host installation can lack the free disk for a second copy of its cluster.

## Decision drivers

- Release, local development, previews and CI use one major version.
- The 1.x line can keep its minimum major until 2.0.0.
- An image change alone never changes the major of an existing cluster.
- The operator can return to the old release on the old major, with the data from before the window.
- The upgrade fits the free disk of a one-host installation ([ADR 0091](0091-the-signed-helm-chart-is-the-only-supported-deployment-and-one-host-runs-it-on-k3s.md)).
- A one-time upgrade step adds no release artifact.

## Considered options

The supported majors at 1.0.0:

1. **19 only.** An operator of a managed PostgreSQL must wait until the provider offers 19, or upgrade before the window.
2. **18 and 19.** The minimum stays 18 until 2.0.0. PostgreSQL supports 18 until 2030.
   A CI leg on 18 runs for all that time. A changelog cannot use SQL that only 19 accepts.
3. **18 only.** The 1.x line starts one major behind, and its minimum is the major that 19 replaced.

The upgrade of the bundled cluster:

1. **`pg_upgrade` in copy mode, into a new directory on the same volume.** The old cluster stays unmodified.
   A return to it needs no restore.
   The upgrade needs free disk about the size of the old cluster. The copy takes time in proportion to the data.
2. **`pg_upgrade --link`.** It takes seconds and needs little disk.
   After the new server starts, "it is unsafe to use the old cluster" ([pg_upgrade](https://www.postgresql.org/docs/19/pgupgrade.html)).
   A return after that point is a restore from a backup.
3. **`pg_upgrade --swap`.** It needs as little disk as `--link`, but it changes the old directory before the new server starts.
4. **A logical dump and restore**, the path from 17 to 18. The restore builds every index again.
   Thus, the downtime is a multiple of a copy. The disk need is about the same.
5. **The image upgrades every cluster that it finds on an older major.** A merged commit then upgrades each host that follows the default branch, without a backup.
6. **A separate upgrade image with both majors.** It adds a signed image, its SBOM, a lock entry and a scan.

## Decision

1. PostgreSQL 19 is the major version of releases, local development, previews and CI.
   The repository's image ships pg_partman 5.5 from PGDG. Maintenance stays scheduled by the application ([ADR 0018](0018-pg-partman-for-auth-event-partitioning.md)).
2. An external PostgreSQL must run major version 19 for 1.0.0. This replaces the 2026-11-11 update of ADR 0038.
   The release that introduces 19 also accepts 18, so that an existing cluster keeps running until its operator upgrades it.
   A later release before 1.0.0 accepts only 19.
   After 1.0.0, a minor release can add a newer major, after CI tests the release on it.
   The minimum stays 19 until 2.0.0.
3. Persistence is mounted at `/var/lib/postgresql`. The chart's volume claim template keeps the name `data`.
   A renamed volume can initialize an empty database and hide the existing cluster.
4. The image runs the major of the cluster on its volume. An empty volume gets the newest major.
   While the chart supports the previous major, the image carries that major's server binaries and pg_partman.
5. Only the operator starts an upgrade. The operator selects the new major and an upgrade mode in two chart values.
   The mode belongs to one apply, and the chart refuses it in an apply that does not stop every writer.
   Without a mode, the old major keeps running.
6. The upgrade uses `pg_upgrade` in copy mode, or in link mode when the volume cannot hold a copy. Neither is a default.
   The new cluster becomes active only after `pg_upgrade` completes. A failure before that point leaves the old cluster usable.
   After a link that stopped before that point, the image renames `pg_control.old` back.
7. The operator returns to the old major on the volume, while PostgreSQL is stopped. The chart offers no mode for it:
   the chart would start the old cluster with the new image, which rebuilds the indexes for its own glibc.
   The old release's image can have another glibc, so it must find the cluster as it left it.
   The selected major alone never changes the cluster that serves,
   so a value that stays behind cannot hide the writes to the new cluster.
   After a copy, the old cluster is unmodified. After a link, the image refuses the old cluster.
   The operator then moves both clusters aside on the volume, and restores the final archive of the window into a new cluster of the old major.
   Only an explicit approval of the data's owner deletes the clusters that were moved aside.
   The image never starts a copy that is older than its source.
   It also never starts a cluster that a link made part of a newer one, or a linked cluster whose source a restore overwrote.
8. The cluster and the release change in one stopped window with one restore point: the final archive of the old release, taken on the old major, outside the volume.
   Two windows need two archives, and a one-host installation can lack the disk for both.
   The archive returns to the old release, which cannot run on data that the new release migrated.
   `pg_restore` reads it in full, and its checksum is recorded ([Upgrade](../admin/upgrade.mdx#upgrade-the-bundled-postgresql-to-19)).
   No step of the upgrade depends on an off-host backup.
9. Before any role stops, a check reads the live sizes. It stops the window when the return does not fit beside the old clusters.
   The deletion of the old clusters is never part of the plan.

## Consequences

- Good: 1.x keeps one minimum major until 2.0.0, and each new major is a wider limit.
- Good: a merged image changes no running cluster. Each host upgrades in its own stopped window.
- Good: a copy upgrade returns to the old major without a restore.
- Good: a link upgrade fits a volume that has little free space.
- Bad: an operator of a managed PostgreSQL without 19 cannot install 1.0.0.
- Bad: after a link upgrade, a return to 18 is a restore.
  On a full volume, the restore needs the failed clusters deleted first, because the two clusters share their files.
- Bad: writes to the new cluster are not in the old one. A return after writers start again loses them.
- Bad: the image is larger, and the scan covers the server binaries of two majors.

## Confirmation

- The global precondition in `db/master.xml` halts every migration on a PostgreSQL major other than 18 or 19.
  The release that accepts only 19 changes it to 19.
- `scripts/postgres-major-upgrade-test.ts` runs in the seeded upgrade workflow. The latest release seeds an 18 cluster.
  The candidate's image keeps it on 18, then upgrades it in one stopped window, and the candidate migrates on 19.
  The seeded upgrade also runs the candidate on 18.
  The drill fails in these cases:
  - The image starts 19 on the 18 cluster without the operator's value, or while writers run.
  - The schema fingerprint changes, or the candidate's migrations fail after the upgrade.
  - An upgrade that fails, or that is killed before its commit, leaves an 18 cluster that does not start.
  - A link that is killed after its commit does not run 19.
  - A return to 18 after a copy changes the 18 data, or a selected 18 alone leaves 19.
  - After a link, the restore of the final archive into a new 18 cluster loses data.
  - After the restore into a new 18 cluster, the old release does not start.
  - A return from a failed link upgrade, or after a copy, changes the dump, the configuration files or the passwords of the 18 cluster.
  - After a way back, PostgreSQL 18 finds indexes that another glibc built.
  - A link upgrade of the seeded cluster takes more space on the volume than `upgrade-cluster.sh` requires.
    A larger cluster has more partitions and thus a larger catalog, so the operator's rehearsal measures it again.
- The CI backup and restore drill (`scripts/postgres-backup-restore-test.ts`) fails when its target is not PostgreSQL 19.

## Revisit trigger

- PostgreSQL 20 is released.
- An operator cannot install 1.0.0 because the managed service has no PostgreSQL 19.
- The contract release that accepts only 19 is due.

## Sources

- [PostgreSQL versioning policy](https://www.postgresql.org/support/versioning/): each major is supported for five years. 18 stays supported until 2030, so option 2 is possible. Rule 2 rejects it for the contract above.
- [pg_upgrade](https://www.postgresql.org/docs/19/pgupgrade.html): without `--link` or `--swap`, "the old cluster was unmodified". After a link and before the new server starts, removing the `.old` suffix from `pg_control` gives the old cluster back. This gives rules 6 and 7.
- [Official image `PGDATA` contract](https://github.com/docker-library/docs/blob/master/postgres/README.md#pgdata): each major has its own directory below `/var/lib/postgresql`, so that two clusters fit on one volume.

## Already priced and declined

- A volume with the major in its name ([ADR 0038](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0038-postgresql-18-release-baseline.md#decision)).
  A renamed volume can initialize an empty database and hide the existing cluster.
- A new image on the old data directory ([ADR 0038](https://github.com/hephaestus-build/Hephaestus/blob/ba0c7a3512ac1186e672b2d13d1f5766b6876f4d/docs/decisions/0038-postgresql-18-release-baseline.md#decision)).
  The server of the new major cannot read that directory.
