---
"hephaestus": patch
---

The commits of an erased person stay erased. A later sync, push or local Git capture no longer writes the removed message, file list, author or committer again. If GitHub names an erased person on a commit that was not linked to them, Hephaestus also removes that person's part of it. The upgrade marks the commits that earlier erasures emptied, and removes the rest from commits that still name an erased person. A commit that has no message in Hephaestus looks the same, so a later capture cannot add its message or file list. Commit data that an earlier release wrote back without a link to the person stays. You cannot undo the upgrade step: to go back, restore the backup that you took before the upgrade.
