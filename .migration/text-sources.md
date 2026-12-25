#### 🔴 Stop every role before the sources of feedback and answers move

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Keep all roles stopped until the migration ends.

The migration keeps the feedback citations in place and adds the sources of conversation answers.
It checks the records before it removes the two old tables for answers.
The previous release cannot read the new table.
To return to that release, restore the verified backup from before the upgrade.
