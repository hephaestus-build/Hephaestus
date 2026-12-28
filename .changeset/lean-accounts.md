---
"hephaestus": minor
---

Sign-in uses the account role and no longer adds roles from account feature rows.
The web app reads deployment switches when it loads.
Workspace MCP clients can request read, write, and publish permissions for practices.

**Operators:** Stop all server roles before the upgrade. Remove the startup workspace settings and use the workspace setup flow for new workspaces. The API no longer serves `GET /api/user/features`. Connect any MCP client again if its grant included a plan permission.
