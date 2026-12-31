#### 🔴 Stop every role before the activity record goes

- **When:** in the window, after the upgrade
- **Action:** Stop every role, verify the database backup, run the migration, start every role on the new release, and remove the four activity metrics from your own dashboards.

Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades).
The migration deletes the table `activity_event`.
Activity then counts the stored pull requests, merge requests, issues, reviews and comments, so it needs no step to fill it.

The metrics `activity_events_recorded_total`, `activity_events_duplicate_total`, `activity_events_failed_total` and `activity_events_record_duration_by_type_seconds` are gone.
Only the verified database backup brings the deleted rows back.
