---
"hephaestus": minor
---

**API clients:** The activity of all tools is now under `/workspaces/{workspaceSlug}/work`. `GET …/work/overview` counts what happened in a period. `GET …/work/counts` groups the counts, for example by person, and `GET …/work/items` lists the work behind each count.

These addresses are gone: `GET …/activity/people` and all addresses under it, `GET …/activity/me`, `GET …/activity/me/work`, `GET …/activity/work`, `GET …/activity/facets` and `GET …/activity/hidden-contributors`. For the people of a workspace, use `GET …/people`.

The alerts `HephaestusActivityLatencyBudgetBurnFast` and `HephaestusActivityLatencyBudgetBurnSlow` now also cover `GET …/work/overview`, `GET …/work/items`, `GET …/work/counts` and `GET …/work/durations`.
