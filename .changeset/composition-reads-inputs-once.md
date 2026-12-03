---
"hephaestus": minor
---

Feedback for a large review is composed faster and no longer runs out of time as often. A composition now reads the review's retained inputs once, not again on every step. It checks and records each step without reading or rewriting those inputs. The new `agent_job_composition_inputs_read_seconds` metric shows how long each read takes.

**Operators:** this upgrade is a stopped upgrade. Stop every role before the migration runs; see the migration guide.
