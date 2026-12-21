---
"hephaestus": patch
---

Workspace settings now read the connection state and token warning together. The catalog can still identify a disconnected integration when an administrator needs to finish a repair.

The overview offers Sync only after it can confirm the active connection. If access is refused, the page clears the previous sync status.

You can reconnect a disconnected GitLab group from Integrations when your instance supports GitLab. The connection still requires access to the same group.

Hephaestus offers a new GitHub App connection only when the instance has the App ID, the installation link, the private key and both sign-in values. An existing connection does not change.
