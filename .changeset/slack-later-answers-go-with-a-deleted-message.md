---
"hephaestus": patch
---

When a person deletes a message to Hephaestus, the later answers in Slack that used the message now go too. An answer that still waits is not sent. An answer that is less than 24 hours old is deleted from Slack. An older answer stays in Slack.
