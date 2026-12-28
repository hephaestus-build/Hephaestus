#### 🔴 Stop every role before the report states change

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

The migration changes `FILING` and `FILED` to `HANDED_OVER` in `product_feedback_filing`.
The actions in `agent_action` keep their progress and leases.
A previous server cannot read the new state.

If the migration fails or you must go back, [restore the database](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) before you start the previous release.
An image or Helm rollback does not change the report states.
