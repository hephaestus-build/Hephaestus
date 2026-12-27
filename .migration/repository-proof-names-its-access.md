#### 🔴 Stop every role before a repository proof names its connection

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration keeps each proof that counts and checks their number. If the numbers differ, it stops and this step changes nothing.
Changes that ran before this one stay in the database, so do not start the previous release on it. A second try gives the same result.
Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) and report the error of the Job log to the maintainers.

A server of the previous release cannot store what GitHub or GitLab says about a repository on the new schema, so its syncs fail.
To return to the previous release, first restore the database from the backup for this upgrade.
