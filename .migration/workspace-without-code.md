#### 🔴 Stop every role before workspaces can start without Git

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

Earlier versions expect a Git account on each workspace. The migration keeps existing accounts and adds a table for workspace invitations.
