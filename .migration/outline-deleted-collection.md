#### 🔴 Stop every role before an Outline collection can be deleted

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The database now accepts the state `DELETED` for an Outline collection. You run no SQL.
A server of the previous release does not know this state, so it cannot read such a collection.

To go back to the previous release, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
