---
"hephaestus": patch
---

After a database restore, a production server starts with the erasure recovery profile and reapplies later erasures.
Since `v1.0.0-rc.9`, it stopped at startup with a message about background work, and nothing was reapplied.
To restore a backup of `v1.0.0-rc.9` to `v1.0.0-rc.31`, upgrade the restored database to this release with every server stopped. A backup from before `v1.0.0-rc.31` first needs the upgrades that the upgrade path names. Then run the recovery on this release.
