---
"hephaestus": patch
---

Hephaestus disconnects Slack when Slack says that the token has ended. If Slack only refuses the token, for example because the Slack app does not allow the IP address of the server, Hephaestus stops using the Slack data and emails the workspace admins who receive integration alerts. The refusal alone erases nothing; messages are still deleted when their retention period ends. Hephaestus asks Slack again every 10 minutes: it uses the data again when Slack accepts the token, and disconnects Slack when the token has ended.

A review of a Slack thread waits meanwhile, for up to 7 days, and the wait spends none of its attempts. If an attempt runs when the refusal starts, that attempt can fail and counts.

If someone removed the app, a workspace admin selects **Disconnect Slack** to erase the data. The upgrade needs no action. [Connect Slack](https://docs.hephaestus.build/admin/connect-slack#undo) describes each case.
