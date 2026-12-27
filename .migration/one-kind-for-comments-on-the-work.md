#### 🔴 Stop every role before the comments on the work get one kind

- **When:** in the window, after the upgrade
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release. Then change your own dashboards, alert rules and SQL that name the earlier kinds.

The table `agent_action` holds each message that Hephaestus sends.
The migration gives the comments on pull requests, merge requests and issues one kind.
It writes in the new column `operation` what each message does.

The migration Job does this by itself. You run no SQL.
It makes no call to GitHub or GitLab, and it sends and deletes no message.
After the start of the new release, a message that waits goes on if the usual checks before a send still allow it.
For example, Hephaestus withholds a comment if its workspace is not active. A new comment that a review sends must also start within two hours after the end of the review. If these two hours end while the server is stopped, Hephaestus withholds the comment.

| Earlier `kind` | New `kind` | `operation` |
| --- | --- | --- |
| `DELIVER_FEEDBACK` | `WORK_COMMENT` | `POST` or `READBACK` |
| `EDIT_FEEDBACK` | `WORK_COMMENT` | `EDIT` |
| `RETRACT_FEEDBACK` | `WORK_COMMENT` | `RETRACT` |

Do not keep a server of the previous release running after the migration.
It does not know the new kind, and the database refuses its new comments.

**Metrics and alerts.** These metrics have the new value in the label `kind`, and no label for the operation:

- `action_attempts_total`
- `action_ended_total`
- `action_backlog`
- `action_oldest_due_seconds`
- `action_oldest_open_seconds`

The log field `action.kind` also has the new value.

`HephaestusOutboxFailing` counts failed posts, edits and removals together. Thus it can fire earlier than before.
`HephaestusOutboxStalled`, `HephaestusOutboxUncertain` and `HephaestusOutboxWaitingLong` give one alert for the three. Their thresholds stay the same.

**If the migration stops.** It counts the messages before and after the change, and it stops if a number differs.
Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails).
Report the error of the Job log and the version of the previous release to the maintainers.
Do not send the content of a row, and do not change the table by SQL.

**To go back.** Restore the database from the restore point before you start the previous release.
An image or Helm rollback does not undo the change.
