#### 🔴 Stop every role before upgrading account and instance settings

- **When:** before the window, in the window
- **Action:** Back up the database, stop every server role, apply the upgrade, and start the roles at the new version.

The server no longer creates a GitHub or GitLab workspace at startup.
Remove these settings from your deployment.

| Where | Before | After |
| --- | --- | --- |
| Server configuration | `hephaestus.workspace.init-default`, `hephaestus.workspace.default.*`, `hephaestus.workspace.init-gitlab-default`, `hephaestus.workspace.gitlab-default.*` | Remove these properties |
| Server environment | `HEPHAESTUS_WORKSPACE_INIT_DEFAULT`, `GITHUB_PAT_LOGIN`, `GITHUB_PAT`, `GITLAB_WORKSPACE_INIT_DEFAULT`, `GITLAB_GROUP_PATH`, `GITLAB_PAT`, `GITLAB_SERVER_URL` | Remove these variables |

To create the first GitHub workspace in the web app, configure the GitHub App and install it on the organization. The installation selects the repositories to follow.
With the default `ADMIN_ONLY` creation policy, an instance admin adopts the installation, or creates a workspace from **Create workspace**.
To connect a GitLab group to it, link the account on the configured GitLab instance first. Then select **Add group** in **Admin → Integrations**, and choose the group and its projects.
With the `SELF_SERVICE` policy, every signed-in person can create a workspace.

A workspace that was created from these settings stays. Check its members and roles after the upgrade.
An existing token workspace continues to use its stored token. Keep that token active at the provider.
