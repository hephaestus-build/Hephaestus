---
"hephaestus": minor
---

If a server stops during a GitHub sync, another server can continue the same sync.
A repository that you add during a sync gets its first read after that sync.

**Operators:** `SYNC_RUN_ON_STARTUP` now applies only to GitLab. A server start no longer requests an extra GitHub sync.
