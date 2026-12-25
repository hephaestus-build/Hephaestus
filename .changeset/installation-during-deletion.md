---
"hephaestus": patch
---

If someone installs the GitHub App again on an organization while its workspace is being deleted, the deletion no longer takes the new installation with it. The installation waits until the deletion ends. Then it gets a new workspace, or waits for an instance admin if new workspaces need approval.
