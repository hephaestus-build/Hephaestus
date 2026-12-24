#### 🔴 Stop every role before the feedback records of team reviews move

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration moves the rows of `team_feedback` to the new table `review_feedback` and drops the old table.
A server of the previous release still writes the old table, so none can run beside the new release.
You run no SQL. Reviews that ended before the upgrade get no record from it, except the team reviews that already had one. The mentor can add a record later, when it still works on such a review.

To go back to the previous release, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
