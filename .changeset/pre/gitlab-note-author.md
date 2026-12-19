---
"hephaestus": patch
---

A GitLab comment now stays with the person who wrote it, even when someone else edits it.
When a comment arrives before its issue or merge request, Hephaestus now stores that issue or merge request with its author.
A sync now corrects a GitLab comment that an earlier version stored under the person who edited it.
Its activity now counts for its author in every workspace.
Such a corrected diff comment also leaves the editor's review.
An empty review by the editor is removed, with its activity, in every workspace.

Hephaestus no longer stores a new GitLab comment by a person whose data was erased, or a thread with only their comments.
If an earlier version stored such a comment under its editor, Hephaestus now removes its words and author, as the erasure does.
A review command from a person whose data was erased no longer starts a review.
