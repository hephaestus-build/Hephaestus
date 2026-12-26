---
"hephaestus": patch
---

Before Hephaestus sends a Slack notice again, it looks for the earlier one. If it finds that notice, it does not send a second one.

**Operators:** Stop every role for the upgrade. The migration adds three columns to the table `agent_action`, which holds all messages that Hephaestus sends, and fills them for each stored message. A server of the previous release cannot send messages after the migration. The migration sends nothing and deletes nothing. A message that the previous release had started to send is looked up at the provider before it is sent again, and an email is not sent again.
