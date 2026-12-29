#### 🔴 Stop every role before the operator statement and the last restore move

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

The migration moves two things out of the table `instance_settings`. You run no SQL.
The text of **Who runs this server** goes to the table `operator_statement`, and the last restore goes to `database_restore`.
The texts and the times stay the same. A person who dismissed the notice of the last restore does not see it again.

Do not keep a server of the previous release running after the migration. It cannot read these values.

**If the migration stops.** Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails).
If the error names a null value in `database_restore`, the database has only one of the two times of its last restore.
Read `restored_at` and `restore_point` in `instance_settings`, and report both with the error of the Job log to the maintainers.

**To go back.** Restore the database from the restore point of this window before you start the previous release.
