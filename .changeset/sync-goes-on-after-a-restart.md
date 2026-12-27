---
"hephaestus": minor
---

An Outline sync now continues after a restart of the server. The page of the connection shows the same sync, first as **Waiting to continue**.

Hephaestus now reads an Outline collection that you add right after the sync that runs, not up to five minutes later.
The same applies to a collection that you resume, unless that sync already reads it.
A collection whose read failed no longer starts a sync after five minutes. The next sync reads it again, and **Sync now** starts one.

**Operators:** stop every role for this upgrade. The setting `OUTLINE_SYNC_CATCH_UP_DELAY` is gone, so remove it. The new alert `HephaestusSyncWaiting` tells you when no server takes a sync.
