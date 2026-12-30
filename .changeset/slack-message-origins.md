---
"hephaestus": patch
---

Slack thread reviews use the connection that imported the thread.
Hephaestus withholds private messages if it cannot verify channel access within ten pages of members.
The work detail shows reaction counts and attachment types and sizes when Slack confirms access.
Connections keep their existing permissions. If Slack does not report the required permissions, Hephaestus omits these details.

The upgrade reports how many Slack choices have no confirmed team.
Hephaestus blocks messages from these participants until they opt in again for a specific team.
Only messages sent after that choice can appear.
