#### 🔴 Stop every role before commits stay erased

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

From this release on, an erasure marks each commit of the person. The database then refuses the erased message, author and committer, and the new server also does not store the file list again. A server of the previous release does not know the marks. It can store the file list of a marked commit, and an erasure that it runs does not mark every commit. Thus, old and new servers cannot run together.

The migration adds three columns and three triggers. It does not change stored commits.
