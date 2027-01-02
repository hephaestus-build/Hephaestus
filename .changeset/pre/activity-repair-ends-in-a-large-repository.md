---
"hephaestus": patch
---

The repair of the activity after a sync no longer runs for many minutes in a large repository.
Before, one database statement could run so long that the sync of the workspace did not finish before the next restart, and then started again.
