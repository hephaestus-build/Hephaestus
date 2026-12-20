#### 🔴 Stop every role: work without feedback records only observations

- **When:** in the window
- **Action:** Stop every role, then start all roles on the new release.

This release records three new reasons on review jobs: a scan, a backfill, and work that takes no feedback.
An older server that loads such a job cannot read its reason, so no older server may run beside the new one.
The database migration applies on its own.
A rollback stops while a review job records one of the new reasons. Then restore the database backup that you took before the upgrade.
