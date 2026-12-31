#### 🔴 Connect the GitHub App to new GitHub workspaces

- **When:** at the upgrade
- **Action:** Find each program that sends `POST /workspaces` with a GitHub token. Create the workspace without the token, and connect the GitHub App on the page Integrations of the workspace. Do nothing if only the web app creates workspaces.

A new workspace cannot use a GitHub token. A workspace that already reads GitHub with a token does not change.
