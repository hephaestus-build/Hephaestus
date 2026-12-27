#### 🔴 Stop every role before a repository proof names its connection

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration keeps each proof that counts and checks their number. If the numbers differ, it stops and changes nothing. A second try gives the same result, so start the previous release again and report it.
A server of the previous release cannot store what GitHub or GitLab says about a repository on the new schema, so its syncs fail.

To return to the previous release, first restore the database from the backup for this upgrade.
See [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails).
