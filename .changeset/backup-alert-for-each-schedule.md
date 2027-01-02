---
"hephaestus": minor
---

The new warning `HephaestusBackupScheduleStale` fires when one backup schedule stops succeeding, also while the other one succeeds. Before, a weekly full backup that always failed stayed hidden while the differential backups succeeded. The full backup has a limit of 174 hours, and the differential backup has a limit of 54 hours. `HephaestusBackupStale` stays critical and fires when no backup of either schedule completed in the last 30 hours.

`database_backup_age_seconds` now has one series for each backup CronJob, with the label `cronjob`.

**Operators:** If you load your own copy of the alert rules, take over `HephaestusBackupStale` and `HephaestusBackupScheduleStale` from the chart. The old expression of `HephaestusBackupStale` fires each week.
