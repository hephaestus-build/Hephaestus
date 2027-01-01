---
"hephaestus": minor
---

Hephaestus no longer keeps the jobs of reviews from earlier releases. The reviews, their results and their feedback stay.

For operators, the metrics `agent.job.retention.stripped` and `agent.job.retention.deleted` are gone. The read-only diagnosis login no longer has the functions `diagnosis.review_job_runner_timing` and `diagnosis.review_job_limits`, and it can no longer read the table `review_job`. Remove them from your dashboards and queries.
