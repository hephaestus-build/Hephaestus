---
"hephaestus": patch
---

Operators now see when the model gateway refuses a call of the team mentor. `mentor_review_call_refused_total` counts it by reason, the `mentor.review.call_refused` log record names it, and the alert `HephaestusMentorReviewCallsRefused` includes it. Before, the counter, the record and the alert covered only the mentor's reviews for a person or for a piece of work. The counter now reads 0 from start on every server. The team mentor stays off until an operator sets `hephaestus.mentor.review.enabled` and the workspace turns on its team mentor.
