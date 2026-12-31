#### 🔴 Stop every role before removing the stored activity events

- **When:** before the window, in the window
- **Action:** Back up the database, stop every server role, apply the upgrade, and start the roles at the new version.

Activity is now counted from the stored issues, pull requests, merge requests, reviews and comments.
The upgrade thus removes the table `activity_event` with all its rows. It keeps the work itself, and the Git commits and their authors.
The metrics whose names start with `activity_events_` are gone. Remove them from your own dashboards and alerts.
Restore the database backup from before the upgrade to recover the removed events.
