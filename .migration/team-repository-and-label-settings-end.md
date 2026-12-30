#### 🔴 Stop every role: the repository and label settings of teams end

- **When:** before the window, in the window
- **Action:** Follow [Stopped schema upgrades](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Before the upgrade, tell each workspace admin that the Mentor can read repositories that were hidden for a team.

The migration deletes the hidden repositories and the label filters of all teams. The previous release reads these tables. Keep the database backup from before the upgrade: only a restore of it brings the stored choices back.

To leave out a repository after the upgrade, an admin stops the connection from reading it. The Mentor still uses other people's work, and code, only from repositories that the person is confirmed to read. The choice to hide a team or a person does not change.

Remove calls to `addLabelToTeam`, `removeLabelFromTeam` and `updateRepositoryVisibility` from your API clients. They have no replacement.
