#### 🔴 Stop every role before a message can be stopped

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

From this release on, Hephaestus can stop a message whose attempt has not started to send it.
The column `wanted` of `agent_action` then holds the value `NOT_SENT`.
The migration Job allows this value. It changes no row, and it sends nothing. You run no SQL.

Do not run a server of the previous release beside the new one. It cannot read the new value.

**To go back.** Restore the database from the restore point before you start the previous release.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not undo the change.
