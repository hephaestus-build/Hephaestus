#### 🔴 Stop every role before a model call names its step

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration adds one nullable column to `llm_usage_event` for the step of a call.
PostgreSQL holds a short table lock to add the column. It does not rewrite the table or change previous calls.
A server of the previous release does not check the step of a call.

To go back to the previous release, first restore the database from the restore point of this window.
