#### 🔴 Stop every role before the Slack pin store is dropped

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

The migration drops the `slack_dm_producer_pin` table and the `connection.slack_dm_pinning_started_at` column. Nothing ever wrote to the table, so it holds no rows. A server of the previous release reads the dropped column whenever it loads a connection, so it cannot run beside the new schema.
