#### 🔴 Stop every role before reviews store their steps

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration adds the empty table `review_step` and its functions. You run no SQL, and it changes no existing row.

A server of the previous release does not know the table.
Thus, its erasure of a person leaves the steps of a review that a new server stored.
Do not keep such a server running after the migration.

To go back to the previous release, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
