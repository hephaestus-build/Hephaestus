---
"hephaestus": patch
---

If somebody replaces the token of a GitHub connection while a sync runs, the sync goes on.
It repeats the step that ran, such as one repository, with the new token.
This is also true for the first sync of a connection and for the sync of an added repository.
The history backfill still waits for its next run.
Before, the sync stopped when the token changed while Hephaestus read a page. The other repositories waited for the next sync.
