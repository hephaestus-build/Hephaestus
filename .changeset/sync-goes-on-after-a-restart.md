---
"hephaestus": minor
---

An Outline sync now continues after a restart of the server. The page of the connection shows the same sync, first as **Waiting to continue**.

Hephaestus now reads an Outline collection that you add or resume right after the sync that runs, not up to five minutes later.
A collection whose read failed is read again at the next scheduled sync or with **Sync now**, no longer after five minutes.

**Operators:** stop every role for this upgrade. The setting `OUTLINE_SYNC_CATCH_UP_DELAY` is gone, so remove it. The new alert `HephaestusSyncWaiting` tells you when no server takes a sync.
