---
"hephaestus": minor
---

The feedback mode counts no longer have a row for Approve first. Under **Administration → Practices → Review settings → Feedback mode**, and in the setup summary of the workspace, the counts list Off, On request and Automatic. A practice that still holds the old stored value counts as Automatic, as it already behaved.

**Integrators:** `GET /workspaces/{workspaceSlug}/practices/feedback-modes` no longer returns `approveFirst`. The value `APPROVE_FIRST` stays in the feedback mode enum of responses, because results, audit entries and practice versions from before the upgrade can still name it. No request accepts it.
