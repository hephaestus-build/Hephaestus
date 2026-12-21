---
"hephaestus": minor
---

A restore drill can now read the source installation’s backups without writing to them. With `postgresql.backup.readOnly: true`, the clone restores the database and replays the WAL. It takes no backups of its own and keeps its privacy journal in its database.

**Operators:** a restore now needs `postgresql.backup.readOnly`. Set `true` for a drill on a clone and `false` to recover the installation that owns the backups. Without it, the chart refuses to render the restore. An upgrade without a restore needs no action.
