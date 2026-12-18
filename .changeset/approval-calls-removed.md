---
"hephaestus": minor
---

**Integrators:** Approve first has ended, so the API removes what served the approval queue.

- `POST /workspaces/{workspaceSlug}/practices/reviews/feedback/{feedbackId}/decisions` refuses the actions `APPROVE` and `REJECT` with a 400 error. It no longer takes `contentDigest`. It no longer answers 409 for a refused approval.
- The review overview counts and the feedback counts of a practice no longer have `awaitingApproval`.
- A member's review readiness no longer has `approvalBeforePosting`. A feedback card no longer has the state `APPROVAL_REQUIRED`. A card of feedback that cannot be shown says `NONE`.

Past approval decisions stay in the history of the feedback.
