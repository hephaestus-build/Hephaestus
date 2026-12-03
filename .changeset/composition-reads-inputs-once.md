---
"hephaestus": patch
---

Feedback for a large review is composed faster and no longer runs out of time as often. A composition now reads the review's retained inputs once, not again on every step, and it records each step without rewriting them. The new `agent_job_composition_inputs_read_seconds` metric shows how long each read takes.
