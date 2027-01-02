---
"hephaestus": minor
---

If a Slack reply is waiting when you pause a workspace, its next authorization check still fails after you resume the workspace. The server now enforces this rule when it changes the workspace status.

**Operators:** Stop every server role before the migration. Start only the new release after the migration.
