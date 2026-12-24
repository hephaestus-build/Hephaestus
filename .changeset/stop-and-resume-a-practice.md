---
"hephaestus": minor
---

Workspace admins can stop a practice and resume it in Practice setup or with an MCP client. A stopped practice keeps its version, observations, feedback mode and group. Hephaestus starts no review of it and sends no feedback about it, except for a send that is already in progress when the admin stops it. Feedback that waited when the practice was stopped is not sent, even after it is resumed. This also works for a practice edited in the practice repository, and a sync never resumes it.

**Operators:** Plan a short off-peak stop. Stop every role and verify the database backup before the migration. Start all roles on the new release.
