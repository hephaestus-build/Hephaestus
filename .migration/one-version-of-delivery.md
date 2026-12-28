#### 🔴 Stop every role before the outbox changes its restore checks

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

The outbox no longer skips actions based on the payloads that another release can read. The migration puts live actions that skipped a restore check back in the check queue. An action for a disabled Mentor runtime keeps its prior state.

To go back, restore the verified backup before you start the previous release.
