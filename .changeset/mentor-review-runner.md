---
"hephaestus": minor
---

When the mentor produces a workspace's reviews, it now writes its feedback on a person's own pull request or issue after the review seals. It uses the workspace's practice review model, as far as that person's own AI choice allows, and stops if the choice, the team AI rule or the model changes before the call. The feedback goes through the same checks, approval and delivery as other feedback on the work. Each model call counts against the workspace's budget and appears in its usage. A new alert, `HephaestusMentorReviewPassFailing`, fires when one step of the mentor's review work keeps failing.
