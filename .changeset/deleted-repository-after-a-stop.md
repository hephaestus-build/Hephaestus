---
"hephaestus": patch
---

A workspace can stop monitoring a repository before someone deletes it in GitHub. If GitHub tells the workspace about that deletion, Hephaestus now also erases the evidence of the repository's work. This works only for repositories that the workspace stops after this upgrade. For earlier ones, the evidence still ends after its usual 30 days.
