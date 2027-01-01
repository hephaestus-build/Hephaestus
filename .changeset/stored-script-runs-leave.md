---
"hephaestus": minor
---

Hephaestus no longer stores a separate record of each practice script run. Each practice of a review keeps its status and its reason. In the API, a practice of a review has no `script` any more.

For operators, the metric `agent.review.practice_scripts` and the function `diagnosis.review_job_script_run_calls` of the read-only diagnosis login are gone. Remove them from your dashboards and queries.
