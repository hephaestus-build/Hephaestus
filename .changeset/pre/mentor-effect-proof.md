---
"hephaestus": patch
---

New alert `HephaestusMentorAnswerTextMissing` (warning), with the counter `mentor_effect_answer_missing_total`: it fires when the mentor refuses to post an answer in Slack because the answer's text is missing. That is a defect, so report it with the effect id from the server log. No question reaches the mentor in Slack yet, so it posts nothing.
