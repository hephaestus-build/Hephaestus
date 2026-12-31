---
"hephaestus": minor
---

**API clients:** The activity of all tools is now under `/workspaces/{workspaceSlug}/work`. `GET …/work/overview` counts what happened in a period. `GET …/work/counts` groups the counts, for example by person, and `GET …/work/items` lists the work behind each count.

These addresses are gone: all addresses under `GET …/activity`, `GET …/work/activity/summary` and `GET …/work/sources`. For the people of a workspace, use `GET …/people`. For the tools that you can read, use `GET …/tools`.

**Operators:** The alerts `HephaestusActivityLatencyBudgetBurnFast` and `HephaestusActivityLatencyBudgetBurnSlow` now measure `GET …/work/overview`, `GET …/work/items`, `GET …/work/counts` and `GET …/work/durations`. Load the rule file of the release to get them.
