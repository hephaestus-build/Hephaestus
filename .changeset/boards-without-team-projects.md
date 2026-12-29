---
"hephaestus": minor
---

Team projects are removed. With them go join links, project ends, submitted versions and files, team review setups, team reviews and their feedback, the team pages and admin pages, their API routes, trials on a team's board, "Ask privately" with attached team work, class diagram submissions, and the MCP tools `list_team_projects`, `set_team_review_setup` and `remove_team_review_setup`. Teams from GitHub and GitLab stay.

A member can now ask for a review of a FigJam board in the Hephaestus plugin: open the board, select the work, and select **Get feedback**. Hephaestus writes one feedback for everybody on the board. Each current member of the workspace who opens the plugin on that board reads it, with the observations behind it, also for earlier reviews, and can ask for a new review. It does not matter who asked. The observations of a board review name no person and count in no practice standing, trend or total.

Board reviews are off by default. A workspace owner or admin turns them on in **Workspace settings**. The API field `boardReviewsEnabled` replaces `teamMentorEnabled` and keeps its value. The plugin offers only practices whose feedback Hephaestus may post on the work without a request. A member who chose **No AI**, or has not chosen, cannot ask. The page that connects an editor says that the editor can see your workspaces. A board has practices of the kind `design.board`. The source contract is now 3.3.0.

You cannot use boards in **Test workflow** yet.

**The upgrade deletes all stored data of team projects for good**: the projects, members, join links, placements, submitted versions and files, review setups, and the reviews, observations, feedback and trials of team work. Saved practice cases made from those uploads go too, with their notes, files and comparisons. A saved case is a copy of the deleted upload. The upgrade also deletes boards sent before the upgrade, with their reviews, observations and feedback. Reviews and feedback on other work stay, as do personal conversations and practices. Finished data exports of affected members expire. These members can request a new export.

The account export has the schema version 3.0. It has no `teamMessages`, and `boardReviewObservations` holds your observations from board reviews.

**Operators:** Take and verify a database backup if you want to keep any of this data. Stop every role for the upgrade. Change practice folders that you keep outside Hephaestus. The migration guide has the steps.
