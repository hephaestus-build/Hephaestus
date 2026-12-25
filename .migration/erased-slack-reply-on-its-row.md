#### 🔴 Stop every role before the deletes of erased Slack replies move

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

When a person is erased, Hephaestus deletes its own Slack replies to that person.
From this release on, the row in `agent_action` that sent a reply also deletes it.
The migration Job removes the rows of the kind `SLACK_REPLY_DELETE` and the column `first_attempt_at` of `person_data_reply_deletion`.
It sends nothing to Slack. You run no SQL.

Do not keep a server of the previous release running after the migration.
Its erasures fail, because the database refuses the old kind and the column is gone.

An erasure that waits for Slack during the upgrade continues on the new release.
It asks again for each reply that has no result yet. The 24 hours for that delete start again.

**To go back.** Restore the database from the restore point before you start the previous release.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not undo the change.
