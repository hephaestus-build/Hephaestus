---
"hephaestus": minor
---

An admin can now disconnect GitHub, GitLab, Slack or Outline while a synchronization runs.
The disconnect stops the synchronization, and Hephaestus stores nothing more for the ended connection.
The run shows as canceled in the synchronization history. After a reconnect, a new synchronization can start at once.
`DELETE /workspaces/{workspaceSlug}/connections/{id}` no longer answers `409` because a synchronization runs.
