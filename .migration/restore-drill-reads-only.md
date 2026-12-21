#### 🔴 Choose who can write to the backup repository before a restore

- **When:** before the window
- **Action:** With the new chart, set `postgresql.backup.readOnly` to `true` for a drill or `false` for live recovery.

This release is the first with a chart that accepts `postgresql.backup.readOnly`.
The chart requires this choice when `postgresql.backup.restore.enabled` is `true`.
An upgrade without a restore needs no change.

Use the signed chart that matches the backup.
Older charts reject this setting, so omit it on those charts.
For live recovery, use the live repository.
For a drill with an older chart, [use independent copies](https://docs.hephaestus.build/admin/backup-restore#drill-with-an-older-chart).

For a drill with the new chart, clear `privacyJournal.bucket` and use a read-only credential for the backup bucket.
Keep `postgresql.backup.readOnly` set to `true` until you discard the clone, including while PostgreSQL replays the WAL.
See the [isolated restore drill](https://docs.hephaestus.build/admin/backup-restore#isolated-restore-drill).
