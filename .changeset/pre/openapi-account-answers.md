---
"hephaestus": patch
---

For API clients: the API description now gives the answers that the server already sends. `DELETE /workspaces/{workspaceSlug}/mcp-grants/{grantId}` answers 204, `GET /mcp/oauth/authorize` answers 302 with a `Location` header, and the downloads of a data export and of delivered records are JSON files. The server's answers do not change.
