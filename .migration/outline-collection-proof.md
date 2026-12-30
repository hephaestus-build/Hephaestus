#### 🔴 Stop every role before the upgrade changes how Outline collection access is stored

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, back up the database, run the migration, then start every role on the new release.

The previous release cannot read the new values that record when members of the Outline workspace can read a collection.
Existing collections get no new access from the migration. Hephaestus checks the permission when it next reads the list of collections.

To return to the previous release, stop every role and restore the database from the backup you took before the migration.
Then start every role on the previous release.
