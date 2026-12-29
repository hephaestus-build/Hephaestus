#### 🔴 Stop every role before the unused question inbox is removed

- **When:** before the window, in the window
- **Action:** Run the checks below before the upgrade window. Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup and run the migration. Start all roles on the new version.

The migration drops the unused question inbox and its delivery and erasure records. It also removes the producer and author columns from the provider event inbox. The release removes the `HephaestusMentorAnswerTextMissing` alert and the `mentor_effect_answer_missing_total` counter. Conversations, goals and board feedback stay.

An earlier server could store runtime records for personal and work-place reviews when it enabled `hephaestus.practice-review.feedback-producer.allow-mentor-before-advice-erasure` and listed workspaces in `mentor-workspace-ids`. The question inbox migration deletes those runtime records. Only servers that enabled the setting can lose these records. This migration leaves reviews, results and feedback texts in place. The earlier review-writer change removed both settings.

The migration stops and rolls back if a stored board row has a reason that this release removes.
It also stops and rolls back if a personal conversation call or a Mentor attempt call has a run ID.

Before you stop the server for the upgrade, run these read-only queries on the database.
Each count must be zero.
If a count is greater than zero, do not upgrade. Keep the old release running and ask for help.

If the older release does not have a table, skip its query.
If a Mentor table has no `owner_kind` column or the older release has no `BOARD` owner kind, there are no board rows to count in that table. Skip its board query.

```sql
SELECT count(*) FROM mentor_event WHERE owner_kind='BOARD' AND reason IN ('AUTHOR_MISMATCH','ALREADY_OPENED','NO_REQUEST','STALE_REVISION','SOURCE_DELETED','REQUEST_SETTLED','NOT_OWNER','DIVERTED','AUTHOR_NOT_MEMBER','OWNER_REFUSED','MEMBER_UNAVAILABLE');
SELECT count(*) FROM mentor_attempt WHERE owner_kind='BOARD' AND end_reason IN ('CONTINUED','ALREADY_ANSWERED');
SELECT count(*) FROM mentor_request WHERE owner_kind='BOARD' AND end_reason IN ('STOPPED','SOURCE_DELETED','OWNER_UNAVAILABLE','ALREADY_ANSWERED');
SELECT count(*) FROM llm_usage_event WHERE source_type IN ('PERSONAL_CONVERSATION','MENTOR_ATTEMPT') AND run_id IS NOT NULL;
```

To return to the previous version, restore the verified backup with the previous release.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
