---
"hephaestus": minor
---

The `privacy.journal.recorded` event carries the recording time in `privacy.journal.recorded.at`, so a recovery without the journal bucket can order the facts. A recovery manifest lists each course end change as a `TEAM_COURSE_END_CHANGED` fact with its recording time (see the erasure recovery guide).

**Operators:** This upgrade is a stopped upgrade. Stop every role, run the migration, then start all roles on the new release. See *Stop every role before the privacy journal records course end changes* in the migration guide.
