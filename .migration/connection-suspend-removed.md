#### 🔴 Resume or disconnect each suspended connection

- **When:** before the window
- **Action:** Find each connection with the state `SUSPENDED`, and resume or disconnect it while the previous release still runs.

This release has no suspended connections. Only a call to the API could suspend one, so most installations have none.

List them in the application database:

```sql
SELECT c.id, w.slug, c.kind
FROM connection c JOIN workspace w ON w.id = c.workspace_id
WHERE c.state = 'SUSPENDED';
```

If the list is empty, you have nothing to do.
Otherwise, ask an admin of each workspace what to do with the connection.
Hephaestus does not decide it: a resumed connection syncs again, and a disconnect erases the data that Hephaestus stored for the integration.
[Disconnect an integration](https://docs.hephaestus.build/user/integrations#disconnect-an-integration) names this data.

A signed-in workspace admin then sends this request to the previous release for each connection.
Take the workspace slug and the connection ID from the list.
Send the value of the cookie `__Host-XSRF-TOKEN` in the header `X-XSRF-TOKEN`.

```http
PATCH /api/workspaces/{workspaceSlug}/connections/{connectionId}/status
Content-Type: application/json

{"state":"ACTIVE"}
```

Use `{"state":"UNINSTALLED"}` to disconnect.
If the workspace is suspended, [resume it](https://docs.hephaestus.build/user/workspace#resume-a-suspended-workspace) first.
A workspace that closed because GitHub uninstalled the App cannot be resumed. Follow [the GitHub guide](https://docs.hephaestus.build/admin/github-integration) to open it again, or ask its owner to delete it.
Run the query again. Start the upgrade only when it returns no rows.

If a suspended connection is left, the migration stops before its first step and does not change the database.
You do not have to restore a backup. Start the previous release again, and resume or disconnect the connection there.
If the same window also upgraded PostgreSQL to 19, follow [Return to PostgreSQL 18](https://docs.hephaestus.build/admin/upgrade#return-to-postgresql-18) before you start the previous release.
Then start the upgrade again.

Do not start a server of the previous release on the new schema. It can still accept a request to suspend a connection, and the database then refuses the change.
