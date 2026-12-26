---
"hephaestus": patch
---

Hephaestus now stores a team with the ID of its GitHub organization or GitLab group instead of the name. A team shows the name that the organization has now. After the upgrade, a team can be missing from its workspace until the next sync ends, and by default a sync starts every hour. Its settings stay. If no sync finds the team in the 30 days after the upgrade, Hephaestus deletes it. It waits longer when a workspace with settings for the team has not finished a team sync since the upgrade.

**Operators:** Stop every role for the upgrade. Run the migration before starting the new release. A server of the previous release cannot read or store teams after it. To go back, restore the database backup from before the upgrade.
