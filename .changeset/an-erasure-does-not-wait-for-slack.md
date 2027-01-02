---
"hephaestus": minor
---

A person's erasure erases the data in Hephaestus first and then deletes the Slack replies.
It still ends only when Slack deleted each reply, or when an administrator answered for a reply that Slack does not delete.
After a restore, the erasure recovery no longer stops for these replies. The server deletes them after the recovery.
The recovery manifest no longer has `SLACK_REPLIES_SETTLED` facts.
The metric `person_data_slack_reply_deletes_blocked` is gone. Use `person_data_slack_reply_deletes_total` instead.
