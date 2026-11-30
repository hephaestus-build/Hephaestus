#### 🔴 Stop every role before the copy deadline

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, and start only servers of the new release.

A copy on the work that a review sends on its own is now withheld with the stop reason `DEADLINE_PASSED` when it cannot start posting within two hours of the review.
A server of an earlier release cannot read that stop reason, so old and new servers cannot run together.
Follow the [copy deadline upgrade note](https://docs.hephaestus.build/admin/upgrade-notes/copy-deadline) to check the result.
