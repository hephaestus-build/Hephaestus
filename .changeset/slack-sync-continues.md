---
"hephaestus": minor
---

You can now see the first read of a Slack channel in the sync history of the connection.
If the server stops, another server continues the same sync.
If you activate a channel during a sync, Hephaestus checks for new channels again when the sync ends.
A server runs at most two Slack syncs at a time.
The first read of a new channel can wait for a long sync in another workspace.
