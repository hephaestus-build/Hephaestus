---
"hephaestus": patch
---

Hephaestus stops reading a Slack thread for a review if the workspace pauses or a different connection takes over the same Slack team. Before it reads a new channel message, reviews a thread or uses a person's messages, it also checks that the channel belongs to the Slack team that is connected now.
