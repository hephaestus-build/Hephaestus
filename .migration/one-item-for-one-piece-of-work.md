#### 🔴 Stop every role before each piece of work gets one entry

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

This release stores a pull request, an issue or another piece of work one time in a workspace, also if several connections read it.
The new table `item_connection` names the connections. The migration Job fills it and removes the old column. You run no SQL.

Do not keep a server of the previous release running after the migration.
It cannot read the stored work, because the column `connection_id` of the table `item` is gone.

**What the Job log tells you.** The log gives the number of repositories and documents that no connection reads any more.
They keep their history, but they stay ended.
If you connect one of them again, it starts new, and its open pull requests can get a second review and a second comment.
The log also gives the number of Slack threads that were deleted earlier, and of threads that no connection reads.

**If the migration stops.** If the error is `pieces of work have more than one item in a workspace`, a server of an unreleased version stored the same work two times.
This change set has then changed nothing. Changes that ran before it stay in the database, so do not start the previous release on it.

1. Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails). Restore the database before you start the previous release.
2. Report the error of the Job log and the version of the previous release to the maintainers.

Do not change the tables by SQL.

**To go back.** The previous release needs the old column. Restore the database from the restore point first.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not undo the change.
