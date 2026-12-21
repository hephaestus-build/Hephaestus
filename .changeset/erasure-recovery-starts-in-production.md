---
"hephaestus": patch
---

After a database restore, a production server starts with the erasure recovery profile and reapplies later erasures.
Since `v1.0.0-rc.9`, it stopped at startup with a message about background work, and nothing was reapplied.
**Operators:** to restore a backup of `v1.0.0-rc.9` to `v1.0.0-rc.31`, upgrade the restored database to this release with every server stopped. A backup from before `v1.0.0-rc.26` needs an upgrade to `v1.0.0-rc.26` first. Then run the recovery on this release.
