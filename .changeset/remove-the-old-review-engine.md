---
"hephaestus": minor
---

Reviews, conversations and report drafts run only on the workflow runtime. The earlier engine, its sandboxes and the agent image are gone. A review no longer waits for a new budget, so the review queue has no reviews on hold for budget.

**Operators:** Set `HEPHAESTUS_RUNTIME_URL`. The chart sets it for you. Without it, the server starts no review and has no conversation routes. Remove `config.mentorReviewEnabled` from your chart values, because the chart refuses a value that it does not know. Remove the series and the alert that the migration guide names from your own dashboards.
