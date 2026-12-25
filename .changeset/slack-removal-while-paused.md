---
"hephaestus": patch
---

Hephaestus now also handles a removal of the app in Slack while the workspace is suspended: it closes access and erases the workspace's Slack data later. Before, it ignored that notice and kept the data. If several Hephaestus workspaces use the same Slack workspace, it checks and disconnects each of them on its own. Every other Slack event of a suspended workspace still waits or is dropped, as before.

When Hephaestus erases a workspace's Slack data, it now also deletes the Slack events that still wait to be handled. This applies to a removal in Slack and to a disconnect by an admin.
