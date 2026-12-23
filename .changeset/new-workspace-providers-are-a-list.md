---
"hephaestus": minor
---

The API lists the providers that a new workspace can start with. In the answer of `GET /workspaces/providers`, `available` replaces the fields `github` and `gitlab`. Each entry has the provider as `kind` and the address of its setup as `setupUrl`.

**Operators:** If your own program reads this answer, make it accept both forms before the upgrade. The server sends the old form until then. The web app needs no change.
