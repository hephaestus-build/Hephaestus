---
"hephaestus": minor
---

The upgrade deletes the records of who approved or rejected feedback under Approve first, a mode that has ended. Rejected feedback stays rejected, and nobody receives it. Withdrawals and restorations keep their history. The review timing shows the same numbers as before.

The guide of the Chrome extension no longer says that you approve feedback.

**Operators:** The deletion is permanent. Only a backup from before the upgrade can bring the records back. The histogram `practice_review_first_delivery_seconds` loses its label `approval`, so remove the label from your own alert rules and dashboards.

**Integrators:** The API no longer knows the decisions `APPROVE` and `REJECT` on feedback. The history of feedback no longer lists them, and a new research export no longer contains them.
