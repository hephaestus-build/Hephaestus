---
"hephaestus": patch
---

If someone installs the GitHub App again on an organization while its workspace is being deleted, the deletion no longer takes the new installation with it. The installation gets a new workspace, at the latest soon after the deletion has ended, or waits for an instance admin if new workspaces need approval. If a person returns from GitHub, or from another tool that asks them to approve the connection, while the workspace is being deleted, Hephaestus refuses the connection.
