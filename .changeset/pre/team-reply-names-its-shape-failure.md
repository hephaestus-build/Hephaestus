---
"hephaestus": patch
---

The mentor refuses a team post's reply that does not have the tool's shape. Operators now see which field of that reply failed and which rule it broke. The warning `mentor.review.team_reply_refused` has the new field `mentor.reply.shapes`, such as `revisits[].decision:WRONG_FORM`. The new counter `mentor_review_team_reply_shape_total` counts each failure by the part of the reply and the rule. It also counts the revisits and guidance changes that a posted reply leaves out for their shape. Neither holds the text of the reply.
