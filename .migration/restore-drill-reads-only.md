#### 🔴 Choose who can write to the backup repository before a restore

- **When:** before the window
- **Action:** Set `postgresql.backup.readOnly` to `true` for a drill on a clone or `false` for recovery of the installation that owns the backups.

The chart requires this choice when `postgresql.backup.restore.enabled` is `true`.
An upgrade without a restore needs no change.

For a drill, use a bucket credential that can only read and clear `privacyJournal.bucket`.
Keep `postgresql.backup.readOnly` set to `true` until you discard the clone, including while PostgreSQL replays the WAL.
See the [isolated restore drill](https://docs.hephaestus.build/admin/backup-restore#isolated-restore-drill).
