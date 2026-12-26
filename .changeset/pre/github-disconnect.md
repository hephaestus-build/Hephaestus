---
"hephaestus": patch
---

Workspace admins can now disconnect GitHub under **Administration → Integrations**, as they can GitLab, Slack and Outline. The dialog says what Hephaestus erases, what stays, and what you still do yourself. The workspace stays, and the same page connects GitHub again: install the app again, or enter a new token if the workspace uses one. The page names the account. If you connect or reconnect with a token from this version on, a later reconnect also finds the account under a new name.

In a workspace that uses a token, an admin can add a repository that Hephaestus does not know yet. If the token shows only the public members of the GitHub organization, the other members stay in the workspace.
