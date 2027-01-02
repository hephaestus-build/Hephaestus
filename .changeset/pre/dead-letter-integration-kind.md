---
"hephaestus": minor
---

The API for failed events now uses the same provider names as the connections API.

**Operators:** Update clients that read `provider` in a failed event. For example, accept `GITHUB` in place of `github`.
