---
"hephaestus": patch
---

Removes the metric `practice_copy_guardrail_checks_total` and its alert `HephaestusCopyGuardrailRefusing`. The checks behind them never ran, so feedback does not change. Remove the metric from your own dashboards and alert rules if you use it.
