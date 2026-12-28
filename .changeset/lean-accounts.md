---
"hephaestus": minor
---

Sign-in uses the account role and no longer adds roles from account feature rows.
The web app reads deployment switches when it loads.
Workspace MCP clients can request read, write, and publish permissions for practices.

**Operators:** Stop all server roles before the upgrade. Remove the startup workspace settings and use the workspace setup flow for new workspaces. The web app creates GitHub workspaces from an App installation. Its settings select which repositories to follow.
The API no longer serves `GET /api/user/features`. A recovery manifest with an unsupported journal kind now gives `MANIFEST_INVALID`.
