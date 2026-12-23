---
"hephaestus": patch
---

When a person connects GitHub or replaces its token, Hephaestus now asks up to three times when GitHub does not answer a read.
Then it reports the failure.
If GitHub limits the token, the answer says how long to wait.
The reads and writes of the GitHub App itself now wait when GitHub limits the App.
If GitHub limits the App while Hephaestus removes an installation, Hephaestus tries again later and no instance admin has to confirm the removal.
