---
"hephaestus": minor
---

A GitLab sync can continue on another server after a restart.

**Operators:** Remove `config.sync.runOnStartup` from your Helm site file before you upgrade. The chart rejects the key even when its value is `false`. Remove `SYNC_RUN_ON_STARTUP` and `HEPHAESTUS_SYNC_RUN_ON_STARTUP` if you set them. A server continues waiting syncs and requests one sync for a connection if it missed a scheduled sync.
