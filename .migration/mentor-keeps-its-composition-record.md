#### 🔴 Stop every role before the review times move

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

Plan a short off-peak stop. The migration copies the review times and job digests to a new table and removes the old columns.
An older server could write to the old columns after the copy and cannot read them after the migration.
To return to the previous release, restore the verified database backup from before the migration.
