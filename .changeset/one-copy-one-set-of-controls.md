---
"hephaestus": minor
---

On your practice page, a copy on the work now has one set of buttons. Before, when a later review of the same work updated the copy of an earlier review, the cards of both reviews offered **Withdraw** for the same copy. Now only the cards of the newer review have the buttons, and the older card says that a later review of this work updated the copy. If a workspace admin withdrew the newer cards, the older card keeps the buttons.

**API clients:** `GET /workspaces/{workspaceSlug}/practices/feedback/{feedbackId}/card` can return the new copy state `UPDATED_LATER` (`UpdatedLaterCard`), with only the work and no commands. The practice-page read can report `UPDATED_LATER` as a card's copy state.
