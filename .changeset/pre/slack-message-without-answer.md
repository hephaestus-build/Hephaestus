---
"hephaestus": patch
---

The server log now says when Hephaestus does not answer a Slack message that was written before the current Slack connection became active. The check allows for clocks that differ by up to 5 seconds. Look for the event `slack.message_not_answered`.
