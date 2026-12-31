---
"hephaestus": minor
---

`POST /workspaces` now takes only `workspaceSlug` and `displayName`. The workspace starts without a connection, and you are its owner. A request with an account or a token gets a 400 and creates nothing. To connect a GitLab group, send its path and the token to `POST /workspaces/{workspaceSlug}/connections` afterwards. A new workspace cannot start with a GitHub token. Connect GitHub with the GitHub App.

`GET /tools` replaces `GET /workspaces/providers`. Its field `available` lists the code hosts that a workspace can connect and replaces the fields `github` and `gitlab`. Each entry has the tool as `kind` and the address of its setup as `setupUrl`.

**Operators:** If your own program creates workspaces or reads `GET /workspaces/providers`, change it with this upgrade. The web app needs no change.
