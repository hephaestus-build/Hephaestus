#### 🔴 Stop every role before the upgrade converts stored webhook events

- **When:** before the window, in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role before the migration. Start all roles on the new release after the migration succeeds.

Before the window, verify the database backup. Allow space for a second copy of the event inbox and its indexes.

The migration removes the GitHub installation ID, the GitLab group path and external headers such as `X-GitHub-*` and `X-Gitlab-*`.
It discards the parts of an incomplete or invalid GitLab webhook proof. Hephaestus keeps the payload and holds the event without a sender.

The upgrade stops before the first change set if a stored event has any of these values:

- An unknown `Hephaestus-*` field, including a known name with a different case.
- A source URL over 2048 characters, a Slack author ID over 255 characters or a producer over 16 characters.
- An empty GitHub item, Outline document ID, Outline collection ID or Slack message source.
- A `traceparent`, `tracestate` or `baggage` value that is not a JSON string.

If the conversion loses a value that it must keep, the migration stops and rolls back that transaction.
If the migration stops, keep every role stopped. Preserve the original data. Report the failure.
Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) before you retry or return to the previous release.
