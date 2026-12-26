#### 🔴 Stop every role, and update API callers that pause or resume feedback

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release. Update each program that reads or changes `deliveryStatus` or `deliverToMerged` of a workspace.

This release moves the pause of sending of a workspace into the table `feedback_settings`.
The migration Job moves the values by itself. You run no SQL.
A workspace that paused feedback stays paused.

Do not keep a server of the previous release running after the migration.
It cannot read a workspace, because the columns `practice_delivery_status`, `practice_rollout_revision` and `practice_deliver_to_merged` of the table `workspace` are gone.

**Post feedback after merge.** This switch and its variable `PRACTICE_REVIEW_DELIVER_TO_MERGED` are gone. Remove the variable if you set it.
Hephaestus posts no new feedback on merged or closed work, also if it was already waiting at the upgrade.

**API callers.** Do nothing if only the web app uses these addresses.

| Before | After |
| --- | --- |
| `deliveryStatus` in `GET /workspaces/{workspaceSlug}/practices/review-settings` | The same field in `GET /workspaces/{workspaceSlug}/feedback-settings` |
| `deliveryStatus` in `PATCH /workspaces/{workspaceSlug}/practices/review-settings` | The same field in `PATCH /workspaces/{workspaceSlug}/feedback-settings`, with the `ETag` of that address in `If-Match` |
| `deliverToMerged` and `reset: ["DELIVER_TO_MERGED"]` | Gone |

Read the new address first, and send the `ETag` of that answer in `If-Match`.
Do not send an `ETag` of the old address to the new one.
Both addresses count their versions with plain numbers, so the new address accepts an `ETag` of the old one if the numbers are equal.
The new address answers 412 if its settings changed after you read them, and 428 to a request without `If-Match`.

🔴 The old address ignores `deliveryStatus`. A program that still sends `PAUSED` there does not pause feedback and gets no error.
The old address also ignores `deliverToMerged`, and answers 400 to `reset: ["DELIVER_TO_MERGED"]`.

**AI clients.** `get_feedback_settings` returns whether feedback is sent or paused. `get_review_settings` no longer returns it.
`set_feedback_delivery` needs the `etag` of `get_feedback_settings`.

**Diagnosis login.** Do nothing if you did not create the login `hephaestus_reader`.
Its queries on `practice_delivery_status`, `practice_rollout_revision` and `practice_deliver_to_merged` of `workspace` fail after the upgrade.
Run [`database-reader.sh`](https://docs.hephaestus.build/admin/monitoring#give-read-access-for-diagnosis) of the new release again. Then `diagnosis.feedback_sending()` returns the pause of each workspace.

**If the migration stops.** The migration compares the pause of each workspace with its row in `feedback_settings` before it removes the columns.
If a row is missing or has another value, it stops and gives the number of these workspaces.
Changes that ran before this one stay in the database, so do not start the previous release on it.

1. Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails). Restore the database before you start the previous release.
2. Report the error of the Job log and the version of the previous release to the maintainers.

Do not change the tables by SQL.

**To go back.** The previous release needs the old columns. Restore the database from the restore point first.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not undo the change.
