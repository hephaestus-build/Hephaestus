---
"hephaestus": patch
---

The upgrade marks each older commit that has no message and no file list, so a later sync or local Git capture stores neither for it. An earlier erasure leaves such a commit when the person was a co-author. A commit whose author wrote no message can look the same, and it gets the mark too. Hephaestus can then hide a review result about its pull request, if the result does not record who made the change. The upgrade does the same for the committer of an older commit that has none, but not for a GitLab commit that still waits for its committer.

**Operators:** You cannot undo this step. To go back, restore the backup that you took before the upgrade.
