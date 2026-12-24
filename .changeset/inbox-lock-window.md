---
"hephaestus": patch
---

A database lock can no longer make Hephaestus retry a webhook forever. If the lock still blocks a retry after the 6-hour window, the event becomes a failed event. An administrator can replay it.
