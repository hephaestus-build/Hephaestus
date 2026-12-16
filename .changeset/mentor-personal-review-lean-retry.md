---
"hephaestus": patch
---

When the model's output limit cuts the mentor's answer to a person's review or a work place's review, the mentor now asks once more with the reasoning effort `none`, as it does for a team review. This retry happens only when an admin set a reasoning effort on the model, and never on the Messages API. The review ends with `OUTPUT_LIMIT` only when the second answer is cut too.
