#### 🔴 Stop every role before the problems of a connection move

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration moves each stored problem of a connection to the new column `connection.problems` and removes the column `connection.attention_problem`. You run no SQL.
A server of the previous release names the removed column, so the database refuses its reads and writes of connections.

To go back to the previous release, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not bring the column back.
