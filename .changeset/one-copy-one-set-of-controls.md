---
"hephaestus": minor
---

On your practice page, a copy on the work now has its buttons on one card only. Before, when a later review of the same work updated the copy of an earlier review, the cards of both reviews offered **Withdraw** for the same copy. Now the newer card manages the copy, and the older card says that a later review of this work updated it.

**API clients:** `GET /workspaces/{workspaceSlug}/practices/feedback/{feedbackId}/card` can return the new copy state `UPDATED_LATER` (`UpdatedLaterCard`), with only the work and no commands. The practice-page read can report `UPDATED_LATER` as a card's copy state.
