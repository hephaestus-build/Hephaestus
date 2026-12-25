---
"hephaestus": patch
---

A review of a GitHub issue or pull request misses comments less often when a sync of the same work runs at the same time.
Before, the read of the comments and the sync could each wait for the other, and the database then stopped one of them.
