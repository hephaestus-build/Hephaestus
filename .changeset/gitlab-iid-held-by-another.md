---
"hephaestus": patch
---

A GitLab issue or merge request created at the number of a deleted one no longer takes over the stored work of the deleted item, with its feedback and history.
Hephaestus leaves the new item unstored for now, writes a warning that names both items, and counts each case in `scm_item_identity_refusals_total`.
