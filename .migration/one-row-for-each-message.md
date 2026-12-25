#### 🔴 Stop every role before the table of messages changes

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The table `agent_action` holds each message that Hephaestus sends: comments, Slack messages, emails and product-feedback issues.
From this release on, each row also says what the message wants at the provider and what was last seen there.
The migration Job fills this in by itself. You run no SQL.
It makes no call to GitHub, GitLab, Slack or Outline, and it sends and deletes no message.
It reads and writes the whole table once, so it needs free disk space for a second copy of the table.

Do not keep a server of the previous release running after the migration.
It cannot store a new message, because the database refuses the old form.

**Messages that were on their way.** The previous release can stop while it sends a message.
The new release first looks for such a message at the provider.
It does not send such an email again, because nobody can look for an email. Its row ends as `UNCERTAIN`.

**If the migration stops.** The migration counts the messages of each kind before and after the change.
If a number differs, or if a row has the state `PROPOSED`, it stops. No release writes `PROPOSED`.
Changes that ran before this one stay in the database, so do not start the previous release on it.

1. Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails). Restore the database before you start the previous release.
2. Report the error of the Job log and the version of the previous release to the maintainers. Do not send the content of a row.

Do not change the table by SQL.

**To go back.** The previous release cannot write the new form. Restore the database from the restore point first.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not undo the change.
