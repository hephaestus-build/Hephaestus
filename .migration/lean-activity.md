#### 🔴 Stop every role before removing retired activity events

- **When:** before the window, in the window
- **Action:** Back up the database, stop every server role, apply the upgrade, and start the roles at the new version.

The upgrade deletes 15 retired kinds of activity events, including commit events, label changes, edits, and deletions. It keeps every kind that Activity shows, seven kinds from earlier releases, and the Git commits and their authors.
Restore the pre-upgrade database backup to recover the removed events.
