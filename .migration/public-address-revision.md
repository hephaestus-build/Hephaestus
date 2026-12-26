#### 🔴 Stop every role before the public address moves

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

The migration moves the public address, its confirmation time and the hold on provider changes to one table.
It keeps their values and revision. An older server cannot read these settings after the migration.
To go back, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
