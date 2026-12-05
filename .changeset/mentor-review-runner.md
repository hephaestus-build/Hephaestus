---
"hephaestus": minor
---

When the mentor answers a workspace's reviews (`hephaestus.mentor.review.enabled` and `hephaestus.practice-review.feedback-producer.allow-mentor-before-advice-erasure`, both off by default), the mentor now writes its feedback on a person's own pull request or issue after the review seals. It uses the workspace's practice review model, as far as that person's own AI choice allows. The feedback goes through the same checks, approval and delivery as other feedback on the work. Each model call counts against the workspace's budget and appears in its usage. A new alert, `HephaestusMentorReviewPassFailing`, fires when one step of the mentor's review work keeps failing.
