#### 🔴 Change scripts that send `confirm` for an end of team work

- **When:** after the upgrade
- **Action:** If a script or another API client sends `confirm` for an end of team work, omit it from the first request. Send the values from the `409` answer only after you accept them.

This applies to `PUT /workspaces/{slug}/admin/team-work/retention` and `PUT /workspaces/{slug}/admin/team-projects/{teamProjectId}/work-end`.
The server answers `400` to `confirm: true` and to `confirm: false`.

1. Send the request without `confirm`. Do this also where the script sent `confirm: false`.
2. If the change ends submitted work earlier than planned, the server changes nothing. It answers `409` with the problem type `retention-shortens`.
   Read `versionsShortened`, `versionsEndedNow` and `keepUntil` from that answer. The change cannot be undone.
3. If you do not accept the change, send nothing more.
   If you accept it, send the same request again with these three values as the object `confirm`.
4. If the answer is `409` with `retention-shortens` again, the values changed. Go back to step 2.
