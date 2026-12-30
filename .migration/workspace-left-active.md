#### 🔴 Stop every role before the server takes over Slack authorization at a workspace pause

- **When:** in the window
- **Action:** Stop every server role before the migration. Start only the new release after the migration.

Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades).
The migration removes the database trigger that ends Slack authorization when a workspace leaves the active state.
The previous server depends on this trigger.
Without it, the previous server could send a Slack answer from before a pause after the workspace resumes.

To return to the previous release, stop every server role first.
Restore the database from the backup that you made before the upgrade.
Then start the previous release.
