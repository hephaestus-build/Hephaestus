---
"hephaestus": minor
---

Hephaestus now reads a Slack channel's earlier messages when you start monitoring it, back to the message retention period (30 days by default). Before, it read only the messages after its announcement. People who stopped the use of their channel messages stay excluded, and a channel that is already monitored keeps its starting point. That choice now also stays when Slack is disconnected. A person who allows their messages again is read only from that moment on.
