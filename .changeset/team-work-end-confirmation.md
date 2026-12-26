---
"hephaestus": minor
---

A confirmed end of team work states how many versions it ends, and when. This applies to `PUT /workspaces/{slug}/admin/team-work/retention` and `PUT /workspaces/{slug}/admin/team-projects/{teamProjectId}/work-end`. `confirm` is now an object with the values `versionsShortened`, `versionsEndedNow` and `keepUntil` from the `409 retention-shortens` answer. If they differ from the current values, the request changes nothing and answers `409` again with the current ones.

**Operators:** If a script or another API client sends `confirm` to these two routes, make it send the three values from the answer. The server answers `400` to `confirm: true`. Otherwise, the upgrade needs no action.
