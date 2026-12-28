#### 🔴 Stop every role before upgrading Home

- **When:** before the window, in the window
- **Action:** Verify that the backup restores and stop every role before the migration.

Stop every server, worker and agent role. Make a backup and verify that it restores before you run the migration. Start the new version after the migration completes.

The migration updates stored feedback responses and marks feedback that already reached its recipient as seen. It also adds a store for the versions of mentoring plans that each person has seen. The previous version cannot read an erasure request that names that store.

To go back after the new version has stored Home read records or separate rating notes, restore the verified pre-upgrade backup.
