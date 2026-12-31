---
"hephaestus": minor
---

Reviews, conversations and report drafts run only on the workflow runtime. The earlier engine, its sandboxes and the agent image are gone. A review no longer waits for a new budget, so the review queue has no reviews on hold for budget.

**Operators:** Set `HEPHAESTUS_RUNTIME_URL`. The chart sets it for you. Without it, the server starts no review and has no conversation routes. Remove `config.mentorReviewEnabled` from your chart values, because the chart refuses a value that it does not know. Remove the alert `HephaestusReviewStageSlow` and these series from your own dashboards: `agent_job_total`, `agent_job_duration_seconds`, `agent_job_stage_duration_seconds`, and the `agent_run_*` series that the migration guide names. Use `practice_review_ended_total` and `practice_review_run_age_seconds` instead.
