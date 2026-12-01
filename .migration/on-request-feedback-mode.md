#### 🔴 Stop every role before the On request feedback mode upgrade

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, and start all roles on the new release.

A practice, a practice group or a workspace default can now hold the feedback mode On request.
A server of the previous release cannot read that mode, so the two releases must not run together.
The migration only widens the stored checks. It changes no rows.
