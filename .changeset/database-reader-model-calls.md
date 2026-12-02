---
"hephaestus": patch
---

The read-only diagnosis login `hephaestus_reader` now also reads the token counts, times and closed failure kind of each model call, with the job, run and practice that made it, and the token counts of each practice turn in `diagnosis.review_job_runner_timing`. A new function, `diagnosis.review_job_script_run_calls`, returns the call counts of each practice script run. It also reads the practice, outcome and time of each result. It still reads no model ID, cost, payer, evidence or text. Run `files/database-reader.sh` again to apply the new grants.
