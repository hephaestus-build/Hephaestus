#### 🔴 Stop every role before results and problems move to their new tables

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

This release keeps one row for each quote of a result (`evidence`), one row for each problem of an item (`problem`), and one row for what each result says about a problem (`sighting`).
The migration Job converts every stored result by itself. You run no SQL.
All results stay, also the replaced ones, with their marks and with what people answered.
The job compares the converted texts with the stored ones before it removes the old columns and the table `problem_lineage`.

Do not keep a server of the previous release running after the migration.
It cannot read or save a result, because its table and columns are gone.

**If the migration stops.** The migration changes nothing if one of its checks fails, and the error names the check.
Changes that ran before this one stay in the database, so do not start the previous release on it.

1. Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails). Restore the database before you start the previous release.
2. If the error starts with `Feedback threads still wait for an answer`, start the previous release and wait until no thread waits. Then upgrade again.
3. For any other error, or if the same error comes back, report the error of the Job log and the version of the previous release to the maintainers.

Do not change the tables by SQL.

**To go back.** The previous release needs the old table and columns. Restore the database from the restore point first.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not undo the change.
