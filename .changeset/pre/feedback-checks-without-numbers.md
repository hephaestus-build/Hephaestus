---
"hephaestus": minor
---

The checks of feedback no longer show a number of the workspace settings, which told nobody what had changed. A check that stopped feedback still says why.

The API no longer returns that number. If your own program reads it, remove `admittedRolloutRevision` and `evaluatedRolloutRevision` from the facts of a feedback check, and `revision` from the review settings of a workspace. To change these settings, send `etag` in `If-Match`, as before.
