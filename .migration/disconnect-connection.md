#### 🔴 Update API callers that disconnect an integration

- **When:** before the window
- **Action:** Update each program that changes the state of a connection through the API. Do nothing if only the web app does this.

`DELETE /workspaces/{workspaceSlug}/connections/{id}` disconnects an integration. `PATCH /workspaces/{workspaceSlug}/connections/{id}/status` is gone.

1. Read the connection. Its answer has the new field `etag`.
2. Send the value of `etag` in the header `If-Match` of the `DELETE` request.

| Answer | Meaning |
| --- | --- |
| 204 without a body | The integration is disconnected |
| 409 | A sync is still running and was asked to stop: send the same request again in a moment. Or the integration is off on this server: turn it on first |
| 412 | The state of the connection changed after you read it. Read it again |
| 428 | The request has no `If-Match` |

A request can no longer suspend or resume a connection.
