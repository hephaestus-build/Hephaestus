---
"hephaestus": patch
---

If Slack does not let Hephaestus delete one of its replies, the erasure of a person waits at most 24 hours after it asked for the delete. Before, the 24 hours started at the first attempt.

**Operators:** Stop every role for the upgrade. The migration removes the waiting deletes of Slack replies from the table `agent_action`, and one column from `person_data_reply_deletion`. A server of the previous release cannot erase a person after the migration. An erasure that waits for Slack asks for its deletes again on the new release.
