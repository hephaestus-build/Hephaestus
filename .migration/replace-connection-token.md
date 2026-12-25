#### 🔴 Update API callers that replace a token

- **When:** before the window
- **Action:** Update each program that replaces the token of a connection through the API. Do nothing if only the web app does this.

One request replaces the token for each tool:

| Before | After |
| --- | --- |
| `PATCH /workspaces/{workspaceSlug}/token` with `personalAccessToken` | `PUT /workspaces/{workspaceSlug}/connections/{connectionId}/token` with `token` |
| `PUT /workspaces/{workspaceSlug}/connections/outline/token` with `token` | `PUT /workspaces/{workspaceSlug}/connections/{connectionId}/token` with `token` |

`GET /workspaces/{workspaceSlug}/connections` gives the `id` of each connection.

The answer is 204 without a body. Before, it was the workspace or the state of the Outline key.
A key that Outline refuses, or a key of another Outline workspace, now gets 422. Before, it got 400.
