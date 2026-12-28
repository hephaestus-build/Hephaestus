#### 🔴 Stop every role before removing retired activity events

- **When:** before the window, in the window
- **Action:** Back up the database, stop every server role, apply the upgrade, and start the roles at the new version.

The upgrade removes 15 retired activity event kinds. It keeps seven kinds for the work timeline and every kind that Activity shows. It keeps the Git commits and their authors.
Restore the pre-upgrade database backup to recover the removed events.
