---
"hephaestus": minor
---

A restore drill can now read the source installation’s backups without writing to them. With `postgresql.backup.readOnly: true`, the clone restores the database and replays the WAL. It takes no backups of its own and keeps its privacy journal in its database.

**Operators:** the new chart requires `postgresql.backup.readOnly` for a restore. Set `true` for a drill on a clone and `false` to recover the installation that owns the backups. For a drill with an older chart that lacks this setting, use a separate copy of the backup repository and a separate journal bucket. An upgrade without a restore needs no action.
