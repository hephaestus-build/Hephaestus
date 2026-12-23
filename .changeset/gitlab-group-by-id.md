---
"hephaestus": patch
---

A new GitLab workspace follows the group that you select, also when that group is renamed before you create the workspace. **Reconnect GitLab** finds the group of the workspace after a rename too, and Hephaestus then uses the group's present path. For API clients: `POST /workspaces` takes an optional `accountId`, the ID of the GitLab group. With it, the ID decides which group the workspace follows.
