---
"hephaestus": patch
---

The chart's monitoring stack now runs VictoriaMetrics and vmalert v1.158.0, which include upstream security fixes.
VictoriaMetrics now accepts requests that create a snapshot or delete series only with `POST`.
If you roll back to an earlier release, queries do not find the metrics that were collected after the upgrade.
