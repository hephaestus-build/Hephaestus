---
"hephaestus": patch
---

If GitLab fails or limits requests while the server creates its first GitLab workspace from `hephaestus.workspace.gitlab-default`, the log now says so. Before, it said that the token has no user identity.
