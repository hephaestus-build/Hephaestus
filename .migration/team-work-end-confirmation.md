#### 🔴 Remove the setting and the scripts for the end of team work

- **When:** in the window
- **Action:** Remove `HEPHAESTUS_TEAM_WORK_KEEP_AFTER_PROJECT_END` (Helm `config.teamWorkKeepAfterProjectEnd`) before you start the new release. Remove the scripts that set an end of team work.

The routes `PUT /workspaces/{slug}/admin/team-work/retention` and `PUT /workspaces/{slug}/admin/team-projects/{teamProjectId}/work-end` do not exist any more.
The migration deletes the ends and the settings together with the team projects.
