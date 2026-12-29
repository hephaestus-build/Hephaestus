---
"hephaestus": minor
---

Large practice reviews use less memory when they save results or resume after a server restart.

**Operators:** Stop all roles before migration. An older server cannot continue or save an open review after the migration converts it.

For ended reviews, the migration deletes the file list and the list of texts that a review could cite.
These lists contain file paths, commits and digests. They contain no file contents.
The migration also deletes the list of places that the capture had no permission to read.
The state and reason of each source and the quotes in each result stay.
Only a database backup can restore the deleted lists.
