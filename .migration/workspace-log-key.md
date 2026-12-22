#### 🔴 Update log searches that use `integration.scope.id`

- **When:** after the upgrade
- **Action:** Change each log search and log alert of your own from `context.integration.scope.id` to `context.workspace.id`. Do nothing if you have none.

The log records of failed, late and dropped provider events and of GitLab sync conflicts named the workspace in `integration.scope.id`.
They now name it in `workspace.id`, as other records do.
The alerts and dashboards that Hephaestus ships do not use the old key.
