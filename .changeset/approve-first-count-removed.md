---
"hephaestus": minor
---

**Integrators:** `GET /workspaces/{workspaceSlug}/practices/feedback-modes` no longer returns `approveFirst`. A practice that still holds the old stored value counts as Automatic, as it already behaves. The value `APPROVE_FIRST` stays in the feedback mode enum of responses, because results, audit entries and practice versions from before the upgrade can still name it. No request accepts it. Admins see no change: the counts under **Feedback mode** never listed a mode that no practice uses.
