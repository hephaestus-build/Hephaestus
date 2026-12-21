---
"hephaestus": minor
---

A restore drill on a cloned installation can no longer write to the backups that it restores from. Before, the clone archived its WAL into the same backup bucket, and its scheduled backups could expire a backup of the source installation. Set the new chart value `postgresql.backup.readOnly: true` on the clone: it then restores and replays from the backups, takes no backup of its own and keeps its privacy journal in its database.

**Operators:** a restore now needs `postgresql.backup.readOnly`. Set `true` for a drill on a clone and `false` to recover the installation that owns the backups. Without it, the chart refuses to render the restore. An upgrade without a restore needs no action.
