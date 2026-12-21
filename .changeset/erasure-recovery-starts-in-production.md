---
"hephaestus": patch
---

After a database restore, a production server starts with the erasure recovery profile and reapplies later erasures.
Since `v1.0.0-rc.8`, it stopped at startup with a message about background work, and nothing was reapplied.
**Operators:** to restore a backup of `v1.0.0-rc.8` to `v1.0.0-rc.31`, upgrade the restored database to this release with every server stopped. Then run the recovery.
