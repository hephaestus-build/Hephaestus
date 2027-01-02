---
"hephaestus": minor
---

Hephaestus no longer stores a separate record of each practice script run. The upgrade deletes the stored records of earlier reviews: the error, the start, the duration and the number of model calls of each script. To go back to an earlier release, restore the backup from before the upgrade. Each practice of a review keeps its status and its reason. In the API, a practice of a review has no `script` any more.

For operators, the metric `agent.review.practice_scripts` and the function `diagnosis.review_job_script_run_calls` of the read-only diagnosis login are gone. Remove them from your dashboards and queries. If you use that login, run `files/database-reader.sh` only from this release or a later one: the file of an earlier release names the deleted table and fails.
