---
"hephaestus": patch
---

The updated practices no longer count a link such as `team/docs#12` as issue 12 of the repository under review. A full issue URL for the same repository now counts as a local reference.

Four practices now distinguish an unread issue from a missing link, plan, outcome or acceptance criterion. When you accept the updated criteria, Hephaestus checks these practices again.

For script authors, `issueReferences(text, work.item)` now returns links to other repositories in `elsewhere`. The one-argument call `issueReferences(text)` still returns the same issue numbers.
