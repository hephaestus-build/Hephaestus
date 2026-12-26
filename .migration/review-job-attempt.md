#### 🔴 Stop every role before review jobs get their attempt number

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration adds the column `attempt` to `review_job` and fills it from the runs of the jobs. You run no SQL.
It rewrites the row of each job that a server ever claimed, all in one transaction.
On a large installation, this can take longer, and every role stays stopped until it ends.
A review that ran when you stopped the servers goes on after the upgrade, or runs again.

A server of the previous release that still runs claims a review without this number.
The new release then does not accept what that attempt reports, and the review can get stuck.
If a server claims a review while the migration fills the column, the migration can fail and change no job.
Then stop every role and run it again.

To go back to the previous release, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
