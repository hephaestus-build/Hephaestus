---
"hephaestus": minor
---

Practices are now edited only in Hephaestus. If your workspace kept practices in a practice repository, they stay as they are, with their versions, feedback mode, position and observations. A workspace admin can now edit them in **Practice setup**. A version of such a practice that somebody saved to try can now show under **Review drafts**. A later change in the repository changes no practice. To change many practices at once, use an [MCP client](https://docs.hephaestus.build/admin/mcp-clients). You can still download a practice as files, and an MCP client can check a practice folder and save it as a draft.

If the workspace monitors the repository only for its practices, you can end that. In a token-managed workspace, [stop monitoring the repository](https://docs.hephaestus.build/user/workspace#stop-reading-a-repository-or-project). In a GitHub App workspace, remove the repository from the [app installation on GitHub](https://docs.hephaestus.build/user/workspace#repositories).

**Operators:** Stop every role for the upgrade. Run the migration before starting the new release. A server of the previous release cannot read practices after it. To go back, restore the database backup from before the upgrade. Remove calls to the REST routes under `/practice-repository` and to the MCP tools `get_practice_repository` and `sync_practice_repository` from your scripts: they are gone. The API and the MCP tools no longer return `editedIn`.
