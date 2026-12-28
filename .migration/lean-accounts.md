#### 🔴 Stop every role before upgrading account and instance settings

- **When:** before the window, in the window
- **Action:** Back up the database, stop every server role, apply the upgrade, and start the roles at the new version.

Remove `hephaestus.workspace.init-default`, `hephaestus.workspace.default`, `hephaestus.workspace.init-gitlab-default`, and `hephaestus.workspace.gitlab-default` from server configuration.
Create new GitLab workspaces from a signed-in account that links to the configured GitLab instance.
For a new GitHub workspace, install the configured GitHub App on the organization.
The upgrade revokes any open MCP grant that names a retired plan scope. Reconnect those clients with the practice permissions they need.
