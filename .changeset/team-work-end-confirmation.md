---
"hephaestus": minor
---

A confirmed end of team work states how many versions it ends, and when. This applies to `PUT /workspaces/{slug}/admin/team-work/retention` and `PUT /workspaces/{slug}/admin/team-projects/{teamProjectId}/work-end`. `confirm` is now an object with the values `versionsShortened`, `versionsEndedNow` and `keepUntil` from the `409 retention-shortens` answer. If the change still ends work earlier than planned and the values differ from the current ones, the request changes nothing and answers `409` again with the current values. If the change ends no work earlier, the server sets the end and ignores a complete `confirm`.

**Operators:** If a script or another API client sends `confirm` to these two routes, make its first request omit `confirm`, also instead of `confirm: false`. Send the three values only after somebody read the `409` answer and accepted it. The server answers `400` to `confirm: true` and `confirm: false`. Otherwise, the upgrade needs no action.
