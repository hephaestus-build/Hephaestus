---
"hephaestus": patch
---

When GitHub ends the suspension of an installation, the sync of its workspace now also adds the repositories that the installation got during the suspension. The sync now also runs if the suspension ended while the server was stopped and `SYNC_RUN_ON_STARTUP` is `false`.
