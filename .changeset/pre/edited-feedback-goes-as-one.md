---
"hephaestus": patch
---

Feedback that Hephaestus edited is now deleted with all its versions together. Before, the retention job or a data erasure could delete the first version and keep a later one. If an admin had withdrawn the first version, the later one could then appear again, also in a new data export. The retention job now waits until the newest version passes the retention period, so an earlier version can stay up to twice that long. A data erasure removes all versions at once.
