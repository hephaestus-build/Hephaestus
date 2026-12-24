---
"hephaestus": patch
---

The upgrade marks the commits that it recognizes as emptied by an earlier erasure, so a later sync, push or local Git capture does not write the removed data again. It also removes the person's part from commits that still name an erased person. If the person wrote or co-wrote the commit, their part includes the file list. A commit that names no erased person as author or co-author keeps its file list. An empty message alone does not mark a commit. If an earlier release wrote the message body of a marked commit back, the upgrade removes it again. Commit data that an earlier release wrote back without a link to the person stays.

**Operators:** You cannot undo this step. To go back, restore the backup that you took before the upgrade. See *Keep the backup from before the erased commits are marked* in the migration guide.
