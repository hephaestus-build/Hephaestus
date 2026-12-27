#### 🔴 Stop every role before the sync state leaves the workspace

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration copies the repository selection and the times of the last syncs of each workspace that is not purged into the table `workspace_sync_state`.
It checks each copy before it removes the columns from `workspace`. If a copy differs, it stops and this step changes nothing.
Changes that ran before this one stay in the database, so do not start the previous release on it. A second try gives the same result.
Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) and report the error of the Job log to the maintainers.

It also removes `workspace.users_synced_at`, which nothing reads.
A server of the previous release cannot run on the new schema, because it still reads these columns.
To return to the previous release, first restore the database from the backup for this upgrade.
