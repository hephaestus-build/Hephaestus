#### 🔴 Stop every role before a deleted sandbox starts the next work

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

The migration removes the trigger that told the servers about a deleted sandbox of a report draft.
The server that deletes a sandbox now starts the next work itself. The migration changes no data.
