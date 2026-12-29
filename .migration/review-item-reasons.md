#### 🔴 Stop every role before the migration removes messages from review items

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

An older server can write a message on the review item after the migration.
The migration deletes the text from the workflow or server that explained why a practice had no result.
Some messages were stored only on the review item.
The reason code stays. Only a backup can restore the text.
