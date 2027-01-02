#### 🔴 Change your own copy of the backup alerts

- **When:** in the window
- **Action:** If you load your own copy of the alert rules, take over `HephaestusBackupStale` and `HephaestusBackupScheduleStale` from the chart.

`database_backup_age_seconds` now has one series for each backup CronJob, with the label `cronjob`.
The old expression of `HephaestusBackupStale` then fires each week, because the full backup runs once a week.

Use this expression for `HephaestusBackupStale`:

```text
min(max by (cronjob) (database_backup_age_seconds{job="hephaestus"})) > 30 * 3600
```

If you changed `postgresql.backup.schedule`, also change the limits of both alerts.
If you use the alert rules of the chart without changes, do nothing.
