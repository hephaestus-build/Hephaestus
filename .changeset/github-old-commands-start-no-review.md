---
"hephaestus": patch
---

A `/hephaestus review` command in an old GitHub comment that the history sync reads starts no review.
Before, a pull request with many comments could start one.
If GitHub gives only a part of the labels or milestones of a repository, the next sync reads them again.
A pull request that Hephaestus first learns from a review or a review comment now also gets its labels, assignees and milestone.
