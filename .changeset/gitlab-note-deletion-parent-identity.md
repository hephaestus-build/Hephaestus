---
"hephaestus": patch
---

When GitLab gives the number of a deleted issue or merge request to a new one, the nightly check no longer removes the comments of the original. It now confirms that the number still belongs to the same item before it removes a comment. The check also covers items with very long comments, which it skipped before. For these items, it can now remove comments that people deleted in GitLab earlier.
