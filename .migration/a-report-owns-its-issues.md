#### 🔴 Stop every role before the issues of reports move to the outbox

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

This release keeps one row in the table `agent_action` for each GitHub issue of a report from **Send feedback**.
The migration Job makes these rows by itself. You run no SQL.
It moves the issue number, the node ID and the repository of each issue, each GitHub write that still waits, and each manual step in **Needs action**.
Then it removes the table `product_feedback_cleanup` and the moved columns of the table `product_feedback_filing`.

Do not keep a server of the previous release running after the migration.
It cannot file, publish or erase a report, because its table and columns are gone.

**If the migration stops.** The migration checks the issues before it removes the table and the columns.
If an issue or a waiting write does not fit, it stops, and the error names it.
Changes that ran before this one stay in the database, so do not start the previous release on it.

1. Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails). Restore the database before you start the previous release.
2. If the error starts with `A waiting action belongs to no issue of its report`, start the previous release and let the waiting writes to GitHub finish. Then upgrade again.
3. For any other error, or if the same error comes back, report the error of the Job log and the version of the previous release to the maintainers.

Do not change the tables by SQL.

**To go back.** The previous release needs the old table and columns. Restore the database from the restore point first.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not undo the change.
