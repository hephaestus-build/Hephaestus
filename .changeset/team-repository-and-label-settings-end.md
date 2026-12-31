---
"hephaestus": minor
---

The Mentor can read repositories that an admin had hidden for a team. To leave out a repository, stop the connection from reading it. The Mentor still uses other people's work, and code, only from repositories that the person is confirmed to read.

The two team settings on the **Team setup** tab are removed: which repositories count for a team, and which labels limit its reviews. A team's activity now counts all work in the repositories that the team can access. The API calls for these settings are removed too, and a team in the API has no labels.

The upgrade deletes the stored choices. Only a restore of the database backup from before the upgrade brings them back. The choice to hide a team or a person does not change.

**Operators:** Stop every role and verify the database backup before the migration. Before the upgrade, tell each workspace admin that the Mentor can read repositories that were hidden for a team.
