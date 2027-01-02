---
"hephaestus": patch
---

When Slack limits a message or a channel join, Hephaestus waits and sends it later, also when Slack reports the limit in an HTTP 200 answer. When Slack refuses a write for good, the log record `slack.write.refused` names Slack's error code.
