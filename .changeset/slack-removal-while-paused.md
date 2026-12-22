---
"hephaestus": patch
---

Hephaestus now also erases a workspace's Slack data when someone removes the app in Slack while the workspace or its Slack connection is suspended. Before, it ignored that notice and kept the data. If several Hephaestus workspaces use the same Slack workspace, it checks and erases each of them on its own. Every other Slack event of a suspended workspace still waits or is dropped, as before.

When Hephaestus erases a workspace's Slack data, it now also deletes the Slack events that it stored but has not handled yet. This applies to a removal in Slack and to a disconnect by an admin.
