#### 🔴 Stop every role before practices from a repository become editable in Hephaestus

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

A workspace can no longer keep its practices in a practice repository.
The migration makes each practice that a repository edited an ordinary practice. You run no SQL.
Its text, versions, feedback mode, position and observations stay as they are.
A practice that nobody reviews because its folder was removed stays that way.
The configuration history of the workspace gets one entry for each of these practices.
The migration also deletes the stored settings and sync reports of each practice repository.

Do not keep a server of the previous release running after the migration. It reads a column that the migration removed.

Tell the admins of a workspace that used a practice repository:

- A later change in the repository changes no practice. Edit the practices in **Practice setup**, or use an [MCP client](https://docs.hephaestus.build/admin/mcp-clients) to change many at once.
- If a token-managed workspace monitors the repository only for its practices, [stop monitoring it](https://docs.hephaestus.build/user/workspace#stop-reading-a-repository-or-project).
- If a GitHub App workspace monitors the repository only for its practices, remove the repository from the [app installation on GitHub](https://docs.hephaestus.build/user/workspace#repositories).

Remove these calls from scripts and MCP clients. The routes answer 404, and the tools are unknown:

- each route under `/api/workspaces/<slug>/practice-repository`
- the MCP tools `get_practice_repository` and `sync_practice_repository`

**To go back.** The previous release needs the column that the migration removed. Restore the database from the restore point first.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not bring the column back.
