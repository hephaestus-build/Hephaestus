#### 🔴 Stop every role before the suspension by GitHub moves to the connection

- **When:** in the window, after the upgrade
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release. Then resume each workspace that GitHub suspended before an upgrade from 1.0.0-rc.31.

If someone suspends the GitHub App, the workspace now stays active, and only the work with GitHub waits.
The migration Job makes each workspace active that only GitHub suspended. You run no SQL.
A workspace that an admin suspended stays suspended. A closed workspace, or one that is being deleted, does not change.

Do not keep a server of the previous release running after the migration. It still suspends the whole workspace if someone suspends the GitHub App.

**After an upgrade from 1.0.0-rc.31**, a workspace that GitHub suspended is still suspended.
That release did not record who suspended a workspace, so the migration treats each one as suspended by an admin.
Open the workspace and select **Resume workspace**.

If a dashboard or an alert reads `agent_run_runs`, its label `hold_reason` has the new value `source_paused`.

**To go back.** The previous release cannot work on the database of this release. Restore the database from the restore point first.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
