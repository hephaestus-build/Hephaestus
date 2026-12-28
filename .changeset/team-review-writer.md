---
"hephaestus": minor
---

Hephaestus now uses the review to write feedback about a person's work.
It removes the two settings under `hephaestus.practice-review.feedback-producer`.

**Operators:** Stop every role for this upgrade. If the migration reports unfinished feedback, let the earlier release finish it before you try again. The release also removes the alerts, metrics and log records of the earlier writer: remove them from your own dashboards and alert routes. See _Stop every role before the review writer changes_ in the migration guide, which names each one.
