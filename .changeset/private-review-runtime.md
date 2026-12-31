---
"hephaestus": minor
---

Practice reviews and conversations now use one private workflow runtime. The chart uses the signed image in `images.runtime` and no longer accepts `images.agent` or `sandbox` settings. The runtime deletes its state of a review 30 days after the capture of the work.

**Your earlier conversations with Hephaestus are gone after this upgrade.** All their messages are deleted, also the weekly digests in them, and you start with an empty conversation. Your goals, your feedback and your messages in Slack stay. To keep a conversation, download your data before the upgrade.

**Operators:** Tell your users before the window that the upgrade deletes their conversations. Stop all roles and verify the backup before the migration. The migration ends each open review. It deletes earlier conversations and the step details of earlier reviews. Results, feedback and goals stay. A workflow that you changed does not run until you publish it again. Supply model bindings and separate storage for workflow state and evidence. If you supply priority classes, use `roles` and `backups`. Remove `server.drainTimeoutSeconds` and `server.modelOutageWindowSeconds`.
