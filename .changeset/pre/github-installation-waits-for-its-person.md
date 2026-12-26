---
"hephaestus": patch
---

Connecting GitHub to a workspace no longer fails because the new installation of the GitHub App got a workspace of its own first. While someone connects GitHub, a new installation waits. If that person does not finish, Hephaestus creates the workspace about 17 minutes after they started. The setup page and **GitHub installations** say that the installation waits and does not need an approval. A new connection always runs its full first sync, also when `SYNC_RUN_ON_STARTUP` is `false`.
