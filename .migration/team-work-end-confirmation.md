#### 🔴 Send the three values when a script confirms an end of team work

- **When:** after the upgrade
- **Action:** If a script or another API client confirms an end of team work, make it send the values from the `409` answer in `confirm`.

This applies to `PUT /workspaces/{slug}/admin/team-work/retention` and `PUT /workspaces/{slug}/admin/team-projects/{teamProjectId}/work-end`.
A change that ends submitted work earlier than planned answers `409` with the problem type `retention-shortens`.
Read `versionsShortened`, `versionsEndedNow` and `keepUntil` from that answer, and check them.
To apply the change, send the same request again with these three values as the object `confirm`.
If the answer is `409` with `retention-shortens` again, check the new values before you send them.
The server answers `400` to `confirm: true`.
