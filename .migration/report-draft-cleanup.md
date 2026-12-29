#### 🔴 Stop every role before the change to report erasure

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role. Verify the database backup. Run the migration. Start every role on the new release.

The previous release relies on a database trigger to remove drafts when it erases a report from **Send feedback**.
The new release does this work in the application.
The migration removes the trigger and its function.
It also prevents deletion of an account or workspace that still has reports.
It checks both foreign keys against the existing reports and changes no report.

Do not start a previous release on this schema.
It can leave draft runs and links to erased reports in the database.

**If the migration fails or you must go back**, keep every role stopped.
Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails).
Restore the database from the verified backup before you start the previous release.
An image rollback alone leaves the new schema in place.
