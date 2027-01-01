---
"hephaestus": minor
---

A restore drill can now read the source installation’s backups without writing to them. With `postgresql.backup.readOnly: true`, the clone restores the database and replays the WAL. It takes no backups of its own and keeps its privacy journal in its database.
