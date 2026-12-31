#### 🔴 Load the alert rules that measure the new activity addresses

- **When:** after the upgrade
- **Action:** Load the [alert rules](https://docs.hephaestus.build/admin/alert-rules) of the release into your Prometheus or vmalert. Update each copied rule, dashboard or query that selects an address below `/activity`.

The alerts `HephaestusActivityLatencyBudgetBurnFast` and `HephaestusActivityLatencyBudgetBurnSlow` measured addresses that this release removes.
The rules of the previous release thus find no requests, and the two alerts cannot fire.

The new rules select `/work/overview`, `/work/items`, `/work/counts` and `/work/durations` of each workspace.
