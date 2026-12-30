---
"hephaestus": patch
---

Slack thread reviews use the connection that imported the thread.
Hephaestus withholds private messages if it cannot verify channel access within ten pages of members.
The work detail shows reaction counts and attachment types and sizes when Slack confirms access.
Connections keep their existing permissions. If Slack does not report the required permissions, Hephaestus omits these details.

The upgrade applies each Slack message preference to the same user ID on each recorded team in the workspace.
Hephaestus uses only messages sent after the latest choice.
