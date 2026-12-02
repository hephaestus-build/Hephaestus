---
"hephaestus": minor
---

An installation with the bundled PostgreSQL and no backup now raises the warning alert `HephaestusBackupNotConfigured` after one hour, besides the install notes. Without a backup, no recovery point exists, and a lost volume loses all data. Turn on the chart's backups ([Back up the database](https://docs.hephaestus.build/admin/backup-restore#back-up-the-database)). If you back up the database another way, set the new optional value `postgresql.backup.externallyManaged: true`: it stops the warning and the alert, and changes nothing else.
