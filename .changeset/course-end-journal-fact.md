---
"hephaestus": minor
---

The `privacy.journal.recorded` event carries the recording time in `privacy.journal.recorded.at`, so a recovery without the journal bucket can order the facts. A recovery manifest lists each default project end change as a `TEAM_WORK_END_CHANGED` fact with its recording time (see the erasure recovery guide).

Each change of the default project end is a privacy fact. Erasure recovery reapplies these facts after a database restore. For a restore point before the upgrade, use the erasure recovery guide to restore approved end dates from earlier log records. Keep those `team_work.retention.changed` records until your oldest backup is newer than this upgrade. Setting or clearing the default project end answers 503 until its recovery record is stored.

**Operators:** This upgrade is a stopped upgrade. Stop every role, run the migration, then start all roles on the new release. See *Stop every role before the privacy journal records default project end changes* in the migration guide.
