#### 🔴 Stop every role before the migration of comments on the work

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

Keep a verified restore point. The migration locks the feedback and copy tables.
It copies each comment and its receipt to the placement table and checks the count and the identifiers.
It stops if a comment is missing or a provider reference has no unique owner.
The migration sends nothing to GitHub or GitLab.

**To go back.** Restore the database from the restore point before you start the previous release.
See [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails).
