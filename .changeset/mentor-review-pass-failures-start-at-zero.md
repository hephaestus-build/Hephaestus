---
"hephaestus": patch
---

The `mentor_review_pass_failures_total` metric now reads 0 for each step from start, so the `HephaestusMentorReviewPassFailing` alert has a series to evaluate before the first failure.
