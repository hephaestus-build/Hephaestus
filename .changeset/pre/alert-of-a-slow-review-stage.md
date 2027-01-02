---
"hephaestus": patch
---

The alert `HephaestusReviewStageSlow` no longer has a part that could not fire. It waited for the stage `sandbox` of `agent_job_stage_duration_seconds`, which the server had stopped recording. The metric no longer has the stage `sandbox` and the outcome `partial`. The alert still fires for a stage that takes more than 10 minutes three times in six hours.
