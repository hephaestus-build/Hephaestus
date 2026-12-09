---
"hephaestus": patch
---

Hephaestus answers each Slack question at most once, also after you restore the database from a backup. A question that Slack already shows an answer for gets no second answer. Its request ends as already answered, and `mentor_requests_already_answered_total` counts it. This release adds a database migration that only widens two checks.
