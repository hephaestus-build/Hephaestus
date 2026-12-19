---
"hephaestus": minor
---

The workspace's course end is now its default project end, because a workspace is not always a course. The team work retention API reads and writes `defaultProjectEndsOn` and `keepAfterProjectEnd` in place of `courseEndsOn` and `keepAfterCourseEnd`. The setting `hephaestus.team-work.keep-after-course-end` (`HEPHAESTUS_TEAM_WORK_KEEP_AFTER_COURSE_END`) is now `hephaestus.team-work.keep-after-project-end` (`HEPHAESTUS_TEAM_WORK_KEEP_AFTER_PROJECT_END`). The Helm value `config.teamWorkKeepAfterCourseEnd` is now `config.teamWorkKeepAfterProjectEnd`. Each stored date stays.

**Operators:** This upgrade is a stopped upgrade. Before the upgrade, rename `config.teamWorkKeepAfterCourseEnd` to `config.teamWorkKeepAfterProjectEnd` in your values: the chart refuses the old value. Outside the chart, rename the setting or its environment variable: the old one no longer has an effect. Then stop every role, run the migration, and start all roles on the new release. See *Stop every role before the course end becomes the default project end* in the migration guide.
