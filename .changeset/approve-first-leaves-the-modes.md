---
"hephaestus": minor
---

**Integrators:** `APPROVE_FIRST` is gone from the feedback modes of the API. `GET /workspaces/{workspaceSlug}/practices?feedbackMode=APPROVE_FIRST` now answers 400, as for any unknown mode. A request that sets the mode was already refused.

Results from before Approve first ended now store Automatic as their mode. They count toward a standing as before. Past approval decisions and audit entries still name Approve first.

The upgrade corrects the stored modes by itself. A rolling upgrade is safe.
