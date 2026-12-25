---
"hephaestus": patch
---

Hephaestus now decides in one way why a call to GitHub or GitLab failed. If GitHub reports a limit only in the text of its answer to product feedback, Hephaestus tries again later. An answer that reports a timeout (HTTP 408) is no longer a refusal.
