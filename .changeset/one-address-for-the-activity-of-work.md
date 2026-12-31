---
"hephaestus": minor
---

**API clients:** The activity of all tools is now under `/workspaces/{workspaceSlug}/work`. `GET …/work/overview` counts what happened in a period. `GET …/work/counts` groups the counts, for example by person, and `GET …/work/items` lists the work behind each count.

These addresses are gone: `GET …/activity/people` and all addresses under it, `GET …/activity/me`, `GET …/activity/me/work`, `GET …/activity/work`, `GET …/activity/facets` and `GET …/activity/hidden-contributors`. For the people of a workspace, use `GET …/people`.

In `GET …/activity/by-source` and `GET …/activity/me/by-source`, a team or group now has the key that the lists of People use, for example `github.team.12`. The parameter `team` takes this key. The fields `id` and `parentId` of a team are gone, and `parentKey` names the team that contains it.
