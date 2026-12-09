---
"hephaestus": minor
---

The `privacy.journal.recorded` event carries the recording time in `privacy.journal.recorded.at`, so a recovery without the journal bucket can order the facts. A recovery manifest lists each default project end change as a `TEAM_WORK_END_CHANGED` fact with its recording time (see the erasure recovery guide).

Each change of the default project end is a privacy fact, so erasure recovery sets the default project end again after a database restore. The operator no longer sets it again through the API. Setting or clearing the default project end answers 503 until its recovery record is stored.

**Operators:** This upgrade is a stopped upgrade. Stop every role, run the migration, then start all roles on the new release. See *Stop every role before the privacy journal records default project end changes* in the migration guide.
