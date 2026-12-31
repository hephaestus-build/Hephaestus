---
"hephaestus": patch
---

When Hephaestus deletes a stored Slack thread, it now also ends the record of the thread among the work of the workspace. This applies when the thread reaches its retention limit, when an admin removes its channel and when the data of a Slack connection is erased.
