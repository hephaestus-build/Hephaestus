---
"hephaestus": minor
---

The log records of failed provider events and GitLab sync conflicts now name the workspace in `workspace.id`, as other records do. Before, they named it in `integration.scope.id`.

**Operators:** If you search or alert on `integration.scope.id` in your logs, use `workspace.id` instead.
