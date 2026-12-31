---
"hephaestus": minor
---

**API clients:** The activity of all tools is now under `/workspaces/{workspaceSlug}/work`. `GET …/work/overview` counts what happened in a period. `GET …/work/counts` groups the counts, for example by person, and `GET …/work/items` lists the work behind each count.

These addresses are gone: `GET …/activity/people` and all addresses under it, `GET …/activity/me`, `GET …/activity/me/work`, `GET …/activity/work`, `GET …/activity/facets`, `GET …/activity/hidden-contributors`, `GET …/activity/by-source` and `GET …/activity/me/by-source`. For the people of a workspace, use `GET …/people`.
