#### 🔴 Stop every role before the upgrade removes the destination from workspace rename records

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

The migration drops `workspace_slug_history.new_slug`.
It keeps each row with the workspace ID, previous address and time of the rename.
The previous release reads and writes the deleted column.
To go back, restore the verified backup from before the migration.
