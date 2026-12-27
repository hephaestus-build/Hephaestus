---
"hephaestus": minor
---

An instance admin can change **Who runs this server** while another admin changes **Hephaestus in numbers**. Each change gives the statement a new revision, so a page from before a restore cannot overwrite it.

**Operators:** Stop every role and verify the backup before the migration. Start all roles on the new release. If a script reads the last restore from the database, read the table `database_restore` instead of `instance_settings`.
