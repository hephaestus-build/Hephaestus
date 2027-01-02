---
"hephaestus": minor
---

Team projects are removed. Teams from GitHub and GitLab stay.

- Join links, project ends, and submitted versions and files go.
- Team review setups, and team reviews with their feedback, go.
- The team pages, the admin pages and their API routes go.
- Trials on a team's board, "Ask privately" with attached team work, and class diagram submissions go.
- The MCP tools `list_team_projects`, `set_team_review_setup` and `remove_team_review_setup` go.

A member can now ask for a review of a FigJam board in the Hephaestus plugin. Open the board, select the work, and select **Get feedback**. Hephaestus writes one feedback for everybody on the board.

Each current member of the workspace who opens the plugin on that board reads the feedback, with the Checks behind it. This is also so for earlier reviews. It does not matter who asked. Each of these members can ask for a new review.

The Checks of a board review name no person and count in no practice standing, trend or total. Board reviews are off by default. A workspace owner or admin turns them on in **Workspace settings**. The API field `boardReviewsEnabled` replaces `teamMentorEnabled` and keeps its value.

The plugin offers only practices whose feedback Hephaestus may post on the work without a request. A member who chose **No AI**, or has not chosen, cannot ask. The page that connects an editor says that the editor can see your workspaces. A board has practices of the kind `design`. The source contract is now 3.3.0. You cannot use boards in **Test workflow** yet.
