---
"hephaestus": patch
---

A GitLab comment now stays with the person who wrote it, even when someone else edits it.
When a comment arrives before its issue or merge request, Hephaestus now stores that issue or merge request with its author.
A sync now corrects a GitLab comment that an earlier version stored under the person who edited it.
Such a corrected diff comment also leaves the editor's review, and an empty review by the editor is removed with its activity.
Hephaestus no longer stores a new GitLab comment by a person whose data was erased, or a thread with only their comments.
A review command from a person whose data was erased no longer starts a review.
