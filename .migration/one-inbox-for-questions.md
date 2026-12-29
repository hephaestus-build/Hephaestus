#### 🔴 Stop every role before the unused question inbox is removed

- **When:** before the window, in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup and run the migration. Start all roles on the new version.

The migration drops the unused question inbox and its delivery and erasure records. It also removes the producer and author columns from the provider event inbox. The release removes the `HephaestusMentorAnswerTextMissing` alert and the `mentor_effect_answer_missing_total` counter. Conversations, goals and board feedback stay.

An earlier server could store runtime records for personal and work-place reviews when it enabled `hephaestus.practice-review.feedback-producer.allow-mentor-before-advice-erasure` and listed workspaces in `mentor-workspace-ids`. The question inbox migration deletes those runtime records. Only servers that enabled the setting can lose these records. This migration leaves reviews, results and feedback texts in place. The earlier review-writer change removed both settings.

The migration deletes closed board runtime records with obsolete reasons and their dependent records.
It clears old run IDs from model calls for personal conversations and Mentor attempts.
The calls keep their tokens and costs.

To return to the previous version, restore the verified backup with the previous release.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
