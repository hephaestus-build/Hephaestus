---
"hephaestus": minor
---

**Operators:** This upgrade removes data that earlier workspace removals left behind. Stop every role and verify your database backup before the upgrade. The migration logs the row count for each store and stops if a record that must stay still needs the data. It removes data only from workspaces marked `PURGED`. To undo the cleanup, restore the backup.
