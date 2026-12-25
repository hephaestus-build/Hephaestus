#### 🔴 Stop every role before the practice settings get their own table

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

This release stores the time when a workspace got its copy of the practice catalog in the new table `practice_settings`.
The table has one row for each workspace, also for a workspace that never got a copy.
The migration Job fills it by itself. You run no SQL.

Do not keep a server of the previous release running after the migration.
It cannot read a workspace, because the column `practice_catalog_installed_at` of the table `workspace` is gone.

**If the migration stops.** The migration compares each workspace with its new row before it removes the column.
If a row is missing or has another time, it stops and gives the number of these workspaces.
Changes that ran before this one stay in the database, so do not start the previous release on it.

1. Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails). Restore the database before you start the previous release.
2. Report the error of the Job log and the version of the previous release to the maintainers.

Do not change the table by SQL.

**To go back.** The previous release needs the old column. Restore the database from the restore point first.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not undo the change.
