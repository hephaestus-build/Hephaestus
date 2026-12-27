#### 🔴 Stop every role before captured work belongs to its review

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

A review now keeps the work that it read when its server stops, and goes on with it.
The migration deletes the stored files of the reviews that run now, and changes the columns of the table `review_attempt_input`.
A review that ran before the upgrade reads its work again. Results and feedback stay as they are.
It adds the empty column `evidence_copy_id` to the tables `review_job`, `review_item` and `result`. You run no SQL.

Do not keep a server of the previous release running after the migration.
It cannot store the files of a review, because the columns that it writes are gone.

**To go back.** Restore the database from the backup before you start the previous release.
See [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails).
