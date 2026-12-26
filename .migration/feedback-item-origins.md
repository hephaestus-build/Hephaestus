#### 🔴 Stop every role before feedback records the kind of work

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

Allow time to update the feedback that has an item. A server of the previous release cannot write that feedback because it omits the kind of work. Its list query can also fail because it gives two columns the same name.

To return to the previous release, first restore the database from the backup for this upgrade.
See [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails).
