---
"hephaestus": minor
---

Hephaestus now answers a question that a team member asks in the discussion of a team review. The answer appears in that discussion only, and every current member of the team can read it. It uses only the review's results that the whole team can already see on the review page, and it cites the results that it uses. Results of a practice set to On request are used only when the question is about them. When the review does not settle the question, the answer says so and does not guess. The answer never names a member, and Hephaestus does not send the asker's name to the AI. The workspace's team AI rule decides whether Hephaestus answers: when an admin turns it off, open questions end without an answer. A question also ends without an answer when the asker takes it back or leaves the team, when the reviewed version ends, or when the answer cannot pass its checks. The discussion shows whether an answer can still come. A member waits for at most three answers at a time in one team.

The counter `mentor_team_question_total` counts the answers by outcome, and a failed answer counts as the step `run` of `mentor_review_pass_failures_total`. No operator action is needed.
