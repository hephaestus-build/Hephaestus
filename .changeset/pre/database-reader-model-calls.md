---
"hephaestus": patch
---

The read-only diagnosis login `hephaestus_reader` reads more to diagnose reviews. The new function `diagnosis.review_job_llm_calls` returns the token counts, times and closed failure kind of each model call of a review job or its practice scripts, but never a call of a conversation. The new function `diagnosis.review_job_script_run_calls` returns the call counts of each practice script run. The new function `diagnosis.review_composition_basis_sizes` returns whether each composition basis is sealed and its size by class of file, without paths or content. `diagnosis.review_job_runner_timing` adds the token counts of each practice turn. The login also reads the practice, outcome and time of each result. It still reads no model ID, cost, payer, evidence or text. Run `files/database-reader.sh` again to apply these grants.
