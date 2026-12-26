---
"hephaestus": minor
---

An instance admin can turn off silent mode while another admin changes other instance settings. Silent mode has a revision of its own, and each change gives a new one.

**Operators:** Stop every role and verify the backup before the migration. Start all roles on the new release. If a script reads silent mode, change `GET /api/admin/settings` to `GET /api/admin/settings/silent-mode`. The response fields `silentModeEngaged`, `silentModeReason`, `silentModeChangedAt` and `silentModeChangedByAccountId` are now `engaged`, `reason`, `changedAt` and `changedByAccountId`. `PATCH /api/admin/settings/silent-mode` keeps its address and its request.
