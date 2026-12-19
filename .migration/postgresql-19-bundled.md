#### 🔴 Stop every role to upgrade the bundled PostgreSQL to 19

- **When:** before the window, in the window
- **Action:** Follow [Upgrade the bundled PostgreSQL to 19](https://docs.hephaestus.build/admin/upgrade#upgrade-the-bundled-postgresql-to-19) in the stopped window of this release. With backups on, set `postgresql.majorVersion`.

Hephaestus 1.0.0 requires PostgreSQL 19. This release runs on PostgreSQL 18 and 19, and a new installation gets 19.
The new image keeps an existing bundled PostgreSQL 18 cluster on 18 until you upgrade it.

Upgrade the cluster in the stopped window of this release, with one restore point:
stop every role, take and verify the final archive on PostgreSQL 18, upgrade the cluster, run the migration, then start the new release.
Before you stop anything, [check the free space](https://docs.hephaestus.build/admin/upgrade#check-the-free-space). Without a `GO`, do not start the window.

With `postgresql.upgradeMode: link`, the 18 cluster never starts again after PostgreSQL 19 starts.
The way back is then a restore of the final archive into a new PostgreSQL 18 cluster, and the earlier release.

With `postgresql.backup.enabled`, the chart needs `postgresql.majorVersion`, because pgBackRest reads the data directory of one major version.
The chart of the earlier release does not know this value, so set it in the first apply of this release:
`19` for the upgrade or a new installation, and `18` to stay on PostgreSQL 18.

An external PostgreSQL can run 18 or 19. Upgrade an 18 server before Hephaestus 1.0.0.
