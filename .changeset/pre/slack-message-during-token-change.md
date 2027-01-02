---
"hephaestus": patch
---

A direct message in Slack is now stored with the connection that it arrived on. If the workspace gets a new Slack token at that moment, Hephaestus handles the message again with the new token, and stores it once. If someone disconnects Slack and connects it again, a direct message from before the disconnect is not stored.

A GitLab event that arrives during a token change no longer counts as a failed attempt. If someone suspends the workspace while Hephaestus handles a GitLab event, the event now waits until the workspace is active again. Before, it was lost until the next sync.

The upgrade needs no action.
