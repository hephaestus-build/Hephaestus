#### 🔴 Update clients that delete practices, drafts or groups

- **When:** before the window
- **Action:** Update clients that delete practices, drafts or groups through the API or MCP. No action is necessary if you use only the web app.

Read the item in the workspace. Send its `etag` from the response body, including the quotation marks, in the `If-Match` header of the DELETE request.

| Item | Read with GET | Delete with DELETE |
| --- | --- | --- |
| Practice | `/workspaces/{workspaceSlug}/practices/{slug}` | `/workspaces/{workspaceSlug}/practices/{slug}` |
| Draft | `/workspaces/{workspaceSlug}/practice-drafts/proposals` | `/workspaces/{workspaceSlug}/practice-drafts/{slug}` |
| Group | `/workspaces/{workspaceSlug}/practice-groups/{slug}` | `/workspaces/{workspaceSlug}/practice-groups/{slug}` |

HTTP 428 means the request has no `If-Match` header. HTTP 412 means the tag does not match. Read the item again and confirm the deletion before you send another request.

For MCP, pass the `slug` and `etag` from `get_practice` to `remove_practice`. For a draft, pass both values from `list_practice_proposals` to `remove_practice_draft`.
