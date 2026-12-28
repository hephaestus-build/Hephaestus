#### 🔴 Stop every role before the review engine changes

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration marks open reviews. Each one ends when the new release next picks it up, before a model works on it.
A review that waits for a source, a budget or a model thus stays open until its wait ends.
Hephaestus keeps finished results and sends no new feedback for these reviews.
Let reviews finish before the stop if you need their feedback.

To go back to the previous release, first restore the database from the restore point of this window.
See [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails).
