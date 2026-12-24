#### 🔴 Stop every role before the outcome of a review job moves

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration moves why a review job ended, and how its measurement ended, from `review_job.output` to the new columns `outcome`, `measured_status` and `measured_error` of `review_job`. You run no SQL.

A server of the previous release that still runs writes these values where the new release does not read them.
Then a review can end with a less exact reason.
A review whose measurement timed out can also end as complete, although it is not.
The previous release also does not see the moved values.

To go back to the previous release, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not move the values back.
