---
"hephaestus": minor
---

Practice reviews and conversations now use one private workflow runtime. The chart uses the signed image in `images.runtime` and no longer accepts `images.agent` or `sandbox` settings.

**Operators:** Stop all roles and verify the backup before the migration. The old server cannot resume the new review queue. Supply model bindings and separate storage for workflow state and evidence. If you supply priority classes, use `roles` and `backups`. Remove `server.drainTimeoutSeconds` and `server.modelOutageWindowSeconds`.
