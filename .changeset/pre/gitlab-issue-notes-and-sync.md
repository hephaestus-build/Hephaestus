---
"hephaestus": patch
---

A review of a GitLab issue no longer misses comments when a sync of the same issue runs at the same time.
Before, the database sometimes stopped the read of the comments or the sync.
