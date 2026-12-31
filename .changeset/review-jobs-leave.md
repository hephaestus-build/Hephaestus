---
"hephaestus": minor
---

Hephaestus no longer keeps the jobs of reviews from earlier releases. The upgrade deletes their inputs, outputs, steps and copies of the work. The reviews, their results and their feedback stay. To go back to an earlier release, restore the backup from before the upgrade.

For operators, the metrics `agent.job.retention.stripped` and `agent.job.retention.deleted` are gone. The read-only diagnosis login no longer has the functions `diagnosis.review_job_runner_timing` and `diagnosis.review_job_limits`, and it can no longer read the table `review_job`. Remove them from your dashboards and queries. If you use that login, run `files/database-reader.sh` only from this release or a later one: the file of an earlier release names the deleted table and fails.
