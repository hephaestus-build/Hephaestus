---
"hephaestus": minor
---

The connection token now lists missing Slack permissions. Clients can read `missingPermissions` from `GET /connections/{connectionId}/token`. Hephaestus no longer serves `GET /slack/scopes`.
