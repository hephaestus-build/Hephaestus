---
"hephaestus": patch
---

Hephaestus can send a Slack answer a second time if Slack did not confirm the first post and the complete conversation history has no copy.
It stops after one retry. It also stops if Slack reports the deletion of the answer or if a restore check cannot find the message.
