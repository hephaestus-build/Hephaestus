#### 🔴 Stop every role before the unused question inbox is removed

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup and run the migration. Start all roles on the new version.

The migration drops the unused question inbox and its delivery records. It also removes the producer and author columns from the provider event inbox. The release removes the `HephaestusMentorAnswerTextMissing` alert and the `mentor_effect_answer_missing_total` counter. Conversations, goals and board feedback stay.

To return to the previous version, restore the verified backup with the previous release.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
