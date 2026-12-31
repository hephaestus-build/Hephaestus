#### 🔴 Stop every role before an instance setting moves

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

Plan a short off-peak stop. The migration moves the start of the review history to a table of its own, with its value.
It deletes the stored choice about public activity pages, which no page uses. An older server cannot read the instance settings after the migration.
To go back to the previous release, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
