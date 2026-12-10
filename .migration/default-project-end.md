#### 🔴 Stop every role before the course end becomes the default project end

- **When:** before the window, in the window
- **Action:** Rename `config.teamWorkKeepAfterCourseEnd` to `config.teamWorkKeepAfterProjectEnd` in your values. Then use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades): stop every role, run the migration, and start all roles on the new release.

The workspace's course end is now its default project end.
The migration renames the column `team_work_retention.course_ends_on` to `default_project_ends_on`, and each stored date stays.
A server of the previous release reads the old column, so no server of the previous release may run beside the new one.

The chart refuses the old value, so rename it before the upgrade.
Outside the chart, the old setting and its environment variable no longer have an effect.
Until you rename them, the server keeps team work for the default period of 6 months after the default project end.

| Where | Before | After |
| --- | --- | --- |
| Chart value | `config.teamWorkKeepAfterCourseEnd` | `config.teamWorkKeepAfterProjectEnd` |
| Server settings | `hephaestus.team-work.keep-after-course-end`, `HEPHAESTUS_TEAM_WORK_KEEP_AFTER_COURSE_END` | `hephaestus.team-work.keep-after-project-end`, `HEPHAESTUS_TEAM_WORK_KEEP_AFTER_PROJECT_END` |
| API fields | `courseEndsOn`, `keepAfterCourseEnd` | `defaultProjectEndsOn`, `keepAfterProjectEnd` |
