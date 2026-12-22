---
"hephaestus": patch
---

Fixed: when a sync started while an admin disconnected GitHub or GitLab, one of the two could fail with an error. The disconnect now stops the sync, or the sync does not start.
