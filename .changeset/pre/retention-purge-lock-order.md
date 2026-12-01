---
"hephaestus": patch
---

Deleting a workspace whose review results come from GitHub or GitLab no longer fails sometimes with a database deadlock while the nightly retention job removes old results from the same workspace. Both now wait for each other in turn, and the deletion completes. A workspace that also has results from Outline documents can still, rarely, need a second deletion attempt.
