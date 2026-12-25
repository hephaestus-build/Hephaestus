#### 🔴 Stop every role, and update API callers of the default feedback mode

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release. Update each program that reads or changes the default feedback mode of a workspace.

This release moves the default feedback mode of a workspace, and its switch for the copy on the work, into the table `practice_settings`.
The migration Job moves the values by itself. You run no SQL.

Do not keep a server of the previous release running after the migration.
It cannot read a workspace, because the columns `practice_default_feedback_mode` and `work_copy_enabled` of the table `workspace` are gone.

**API callers.** Do nothing if only the web app uses these addresses.

| Before | After |
| --- | --- |
| `defaultFeedbackMode`, `defaultFeedbackModeOverride` and `workCopyEnabled` in `GET /workspaces/{workspaceSlug}/practices/review-settings` | The same fields in `GET /workspaces/{workspaceSlug}/practice-settings` |
| `defaultFeedbackMode`, `workCopyEnabled` and `reset: ["DEFAULT_FEEDBACK_MODE"]` in `PATCH /workspaces/{workspaceSlug}/practices/review-settings` | The same fields in `PATCH /workspaces/{workspaceSlug}/practice-settings`, with the `ETag` of that address in `If-Match` |

Read the new address first, and send the `ETag` of that answer in `If-Match`.
Do not send an `ETag` of the old address to the new one.
Both addresses count their versions with plain numbers, so the new address accepts an `ETag` of the old one if the numbers are equal.
The new address answers 412 if its settings changed after you read them, and 428 to a request without `If-Match`.

The old address ignores `defaultFeedbackMode` and `workCopyEnabled`. A program that still sends them there changes nothing in the default and gets no error.
The old address answers 400 to `reset: ["DEFAULT_FEEDBACK_MODE"]`.

**AI clients.** `get_practice_settings` returns the default feedback mode. `get_review_settings` no longer returns it.
`set_default_feedback_mode` needs the `etag` of `get_practice_settings`.

**If the migration stops.** The migration compares both values of each workspace with its row in `practice_settings` before it removes the columns.
If a row is missing or has another value, it stops and gives the number of these workspaces.
Changes that ran before this one stay in the database, so do not start the previous release on it.

1. Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails). Restore the database before you start the previous release.
2. Report the error of the Job log and the version of the previous release to the maintainers.

Do not change the tables by SQL.

**To go back.** The previous release needs the old columns. Restore the database from the restore point first.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not undo the change.
