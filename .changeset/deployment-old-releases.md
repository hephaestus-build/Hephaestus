---
"hephaestus": patch
---

The chart, the key script and the pull-based deployment no longer carry rules for hosts and Secrets from before `1.0.0-rc.31`.

**Operators:** The metric `hephaestus_deploy_tooling_pending` and the alert `HephaestusDeployToolingPending` are gone.
Remove them from your own dashboards and silences.
