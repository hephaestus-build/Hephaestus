---
"hephaestus": minor
---

Activity now counts the stored pull requests, merge requests, issues, reviews and comments themselves. Hephaestus keeps no second record of them, so a count always agrees with the work behind it. A data export contains the stored work and no separate activity entries.

**Operators:** The upgrade deletes the table `activity_event`. Only a database backup brings its rows back. The metrics `activity_events_recorded_total`, `activity_events_duplicate_total`, `activity_events_failed_total` and `activity_events_record_duration_by_type_seconds` are gone. Remove them from your own dashboards. The two alerts on slow Activity reads now watch the routes `/work/overview`, `/work/counts`, `/work/items` and `/work/durations`.
