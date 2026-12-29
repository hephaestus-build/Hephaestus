#### 🔴 Stop every role before the migration removes duplicate workflow messages

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

An older server can write a second copy of the message after the migration.
The free text that a practice workflow gave as its reason for no result is deleted. Only a backup can restore it. The reason code stays.
