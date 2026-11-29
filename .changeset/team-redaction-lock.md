---
"hephaestus": patch
---

The database gains one lock for removing a project team's message and guidance text, so that concurrent removals wait for each other instead of deadlocking. Nothing takes it yet, and the upgrade needs no action.
