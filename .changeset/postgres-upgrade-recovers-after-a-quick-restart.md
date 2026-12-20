---
"hephaestus": patch
---

The upgrade of the bundled PostgreSQL 18 to 19 now continues when its container restarts within 2 seconds of a kill. Before, it could take the lock file of the killed server for the new one. It then refused with `did not stop cleanly` and left PostgreSQL 18 unchanged, and only a later try continued.
