---
"hephaestus": patch
---

If GitHub tells a workspace that a repository was deleted, Hephaestus now also erases the evidence of its work if the workspace stopped monitoring the repository before. This works only for repositories that the workspace stops after this upgrade. For earlier ones, the evidence still ends after its usual 30 days.
