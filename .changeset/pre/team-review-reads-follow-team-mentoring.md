---
"hephaestus": patch
---

While the team mentor is off in a workspace, team members can no longer read a team review, its results, its comparison with an earlier review, its file coverage, its discussion, the team's decisions, the team project or the team's submitted versions through the API. They get the same answer as for a review or team that does not exist, and team reviews no longer show their content in members' review, feedback and scan lists. Nothing is deleted: when an admin turns the team mentor on again, everything reads as before. A member can still take back their own question, and a person's data export still holds the team observations addressed to them. For admins who start a trial of a team's board through an MCP client: while the team mentor is off, the start now fails with 422 and the reason that no team AI rule lets a model read the team's work, as a team review request does. Before, it failed with 404 and named the version as unknown.
