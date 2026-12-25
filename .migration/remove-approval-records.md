#### 🔴 Take a verified backup before the approval records are deleted

- **When:** before the window
- **Action:** Take and verify a [database backup](https://docs.hephaestus.build/admin/backup-restore). Remove the label `approval` of `practice_review_first_delivery_seconds` from your own alert rules and dashboards.

The upgrade deletes each approval and each rejection that an admin recorded under Approve first, with its author, time and note.
A rollback of the migration stops, because the deleted records cannot be made again. Only the backup from before the upgrade can bring them back.

Rejected feedback stays rejected, and nobody receives it. Withdrawals and restorations stay.
A selector such as `approval="none"` finds no new samples after the upgrade, so an alert that uses it stays silent. The alert and the dashboard of the chart no longer use the label.
