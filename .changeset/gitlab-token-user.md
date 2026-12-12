---
"hephaestus": patch
---

Hephaestus now checks which GitLab user a token belongs to when it reads the expiry date. If GitLab does not identify that user, Hephaestus skips rotation for that check.
