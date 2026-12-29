#### 🔴 Stop every role before the outbox takes over thread changes

- **When:** in the window, after the upgrade
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role and verify the database backup before the migration. Start all roles on the new release. Change `RESOLVE_FEEDBACK_THREAD` to `WORK_THREAD` in your dashboards, alerts and SQL.

The migration Job moves the delivery records from `feedback_thread_resolution` to `thread_message`.
It changes the kind of the stored actions in `agent_action`. It makes no call to GitHub or GitLab.
After the upgrade, each waiting action checks the thread again before it writes.

Update custom SQL that reads `feedback_thread_resolution`.
Join `thread_message` on `workspace_id` and `id`.
Read `actor`, `generation`, `provider`, `reopens` and `resolve_written` from `thread_message`.
Use `coalesce(wanted, false)` for the old `resolved` value.
For `state`, use `CASE WHEN stop_reason IS NOT NULL THEN 'STOPPED' WHEN wanted IS DISTINCT FROM seen THEN 'PENDING' ELSE 'DONE' END`.
A null `wanted` with a null `seen` does not confirm that the provider reopened the thread.

If a record is missing or the action counts differ, the migration stops.
Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails).
Report the error in the Job log and the version of the previous release. Keep the row contents private.

To go back, restore the verified backup before you start the previous release.
An image or Helm rollback cannot undo the migration.
