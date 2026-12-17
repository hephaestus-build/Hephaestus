#### 🔴 Stop every role before updating Activity repository access

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration adds a generation to each repository's reader list. All servers that update the list must check this generation.
