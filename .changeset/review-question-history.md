---
"hephaestus": minor
---

Review history now shows the questions that each workflow checked and why it withheld an answer.
Use `get_review_answers` with a review ID in place of `get_review_check`.
In `list_reviews`, use `criterionVersionId` to select a question version, `DISPUTED` to find open disputes, and `NO_CHECK` to find questions that the review did not check.
