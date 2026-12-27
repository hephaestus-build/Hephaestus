#### 🔴 Stop every role before team questions close

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup and run the migration. Start all roles on the new version.

An earlier server could still accept team questions and record decisions after the upgrade.
The migration ends waiting and active questions without a new post. A data access request includes the notice with the question.
The migration keeps earlier answers, decisions and guidance. To return to the previous version, restore the backup.
