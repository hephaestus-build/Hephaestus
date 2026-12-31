---
"hephaestus": minor
---

**API clients:** The activity of all tools is now under `/workspaces/{workspaceSlug}/work`. `GET …/work/overview` counts what happened in a period. `GET …/work/counts` groups the counts, for example by person, and `GET …/work/items` lists the work behind each count.

These addresses are gone: `GET …/activity/people` and all addresses under it, `GET …/activity/me`, `GET …/activity/me/work`, `GET …/activity/work`, `GET …/activity/facets` and `GET …/activity/hidden-contributors`. For the people of a workspace, use `GET …/people`.

**Operators:** After the upgrade, load the [alert rules](https://docs.hephaestus.build/admin/alert-rules) of this release. The rules of the previous release measure addresses that are gone, so two alerts cannot fire.

The alerts `HephaestusActivityLatencyBudgetBurnFast` and `HephaestusActivityLatencyBudgetBurnSlow` now also cover the overview, the lists, the counts and the durations of work.
