---
"hephaestus": patch
---

A workspace purge no longer fails with a database deadlock when a personal review finishes at the same time.
When another operation updates the workspace, Hephaestus waits for it to finish before it saves the review result.
A suspended workspace now stops its pending personal reviews, as it already does for team reviews.
