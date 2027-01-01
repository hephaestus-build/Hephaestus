---
"hephaestus": minor
---

API clients can list practice checks with `GET /workspaces/{workspaceSlug}/practices/checks`.
This endpoint replaces `GET /workspaces/{workspaceSlug}/practices/results`.
In the response to `GET /user/work`, read `trace.checks` instead of `trace.results` and `item.reference` instead of `item.label`.
