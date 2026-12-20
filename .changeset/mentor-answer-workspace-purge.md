---
"hephaestus": patch
---

A workspace purge no longer deadlocks with a personal review. When another operation updates the workspace, Hephaestus waits for it to finish before it saves the review result.
