---
"hephaestus": patch
---

If the Hephaestus database does not answer for a short time before feedback is written on the work, the send tries again, within its limit of attempts. The log record `action.attempt.failed` also names the innermost error class in `error.root_type`.
