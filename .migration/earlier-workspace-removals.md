#### 🔴 Stop every role before the cleanup of removed workspaces

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration deletes connection and sync history, Slack channel consent history, feedback copy counters, MCP client grants, actions, work items and their events only for workspaces with status `PURGED`. Active and suspended workspaces keep their records. Leave all roles stopped during the check and deletion so that no new references can appear.

Before deletion, the upgrade logs one `Workspace cleanup preflight` line for each of the nine stores. Each line gives the table name and the number of rows to remove. The counts also appear if a retained reference stops the upgrade.

If an audit entry, growth point, review, review batch, result, feedback, repository setting, usage record or Mentor effect still refers to a grant, action, work item or event, the migration stops before it deletes any rows. Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails). Report the failed check to the maintainers. Keep the references intact. To undo the cleanup, restore the verified pre-upgrade database backup.
