---
"hephaestus": patch
---

If a host cannot read its deployment record, its metrics now report a failed reconciliation. The alert for a failing reconciler fires when this continues for 15 minutes.

The chart, the key script and the pull-based deployment no longer carry rules for hosts and Secrets from before `1.0.0-rc.9`. The metric `hephaestus_deploy_tooling_pending` and the alert `HephaestusDeployToolingPending` are gone: the alert fired only for a host whose deployment record did not name the source commit. The upgrade needs no action. If your own dashboard shows the metric, remove it there.
