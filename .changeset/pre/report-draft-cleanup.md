---
"hephaestus": minor
---

When Hephaestus erases a report from **Send feedback**, it removes the draft runs in the same transaction. The cost records stay without the report ID. The database refuses to delete an account or workspace that still owns reports.

**Operators:** Stop every role before the migration. Verify the database backup. Start every role on the new release after the migration succeeds.
