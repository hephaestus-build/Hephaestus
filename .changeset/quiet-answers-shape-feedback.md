---
"hephaestus": patch
---

When you disagree with a point or mark it not applicable, later feedback on the same work skips that point on the work, on your Practice profile, and in conversation. Your answer stays private.

When recent feedback on the Practice profile already covers a practice, Hephaestus now records a withholding for that practice. It does this even when the developer gave no answer. Staff will see more feedback rows marked “not sent again.”

The `practice_feedback_response_total` counter now groups `disagree` and `not_applicable` under `resolution="other"`. Update dashboards and alerts that filter on either former value to use `other`.
