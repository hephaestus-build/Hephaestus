#### 🔴 Stop every role before a sync can continue on another server

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

A server of the previous release would end a waiting sync as failed after two minutes. It also does not check whether another server continues its sync.
So do not run both releases at the same time.

The migration adds the columns `held_by`, `lost` and `again` to the table `sync_job`. You run no SQL.
A sync that runs when you stop the servers ends as canceled or failed, as before. Its next scheduled sync runs as usual, or select **Sync now**.
A sync whose server was killed can still show as running. If it is an Outline sync, it continues on the new release about three minutes after its last sign of life.
If it is a sync of another tool, the new release ends it as failed within about an hour.

A collection whose read failed no longer starts a sync after five minutes. The next sync reads it again, and **Sync now** starts one.

Remove the environment variable `OUTLINE_SYNC_CATCH_UP_DELAY` if you set it. Its earlier name is `HEPHAESTUS_INTEGRATION_OUTLINE_SYNC_CATCH_UP_DELAY`.
The property `hephaestus.integration.outline.sync.catch-up-delay` is gone too. Hephaestus ignores each of them.

**To go back.** Restore the database from the backup for this upgrade before you start the previous release.
