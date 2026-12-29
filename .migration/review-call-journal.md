#### 🔴 Stop every role to replace the review journal

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration clears the table `review_step` and changes its columns.
The previous release writes to columns that the migration removes.
The calls of earlier reviews are no longer visible. Their results, feedback, model usage and cost stay.
The migration also deletes the record of which sources an earlier review read for each result.

To go back to the previous release, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
