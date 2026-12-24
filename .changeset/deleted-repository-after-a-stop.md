---
"hephaestus": patch
---

If someone deletes a repository in GitHub, Hephaestus now also erases the evidence of its work in a workspace that stopped monitoring the repository before. This works only for repositories that the workspace stops after this upgrade. For earlier ones, the evidence still ends after its usual 30 days.
