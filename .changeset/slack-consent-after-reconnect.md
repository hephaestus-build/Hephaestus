---
"hephaestus": patch
---

If your Slack connection changes while your settings are open, Hephaestus no longer applies your choice to the new connection. It asks you to check the Slack workspace and choose again before it turns on channel messages or personal context in direct messages. You can still turn either setting off.

If your own program turns on one of these settings through the API, it must now send the `bindingRevision` that `GET /user/slack/preferences` returns. Without it, the server answers 409.
