---
"hephaestus": minor
---

API clients can no longer filter `listReviewProblems` and `listReviewResults` by `disagreed`, and `ReviewFeedbackDetail` no longer includes `answer`. These went with private disagreements: a workspace admin does not see whether a developer disagreed or answered.
