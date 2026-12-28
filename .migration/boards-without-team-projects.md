#### 🔴 Stop every role before team projects are deleted

- **When:** in the window, after the upgrade
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release. After the upgrade, change practice folders that you keep outside Hephaestus and your API clients, as this note says below.

The migration deletes this data of every workspace, for good:

- team projects, their members, join links, placements and links to repositories;
- the ends of team projects and the settings for the time that team work is kept;
- the versions and files that a team submitted, and their contents;
- saved practice cases made from those versions, with their files, notes and comparisons. A saved case holds a copy of the deleted upload;
- team review setups;
- the reviews of team work, with their observations, feedback, trials and run records;
- the questions, answers and discussions of team reviews, the team decisions and the team guidance;
- the team work that was attached to messages in conversations.

It also ends each finished data export of a person who was in a team project or submitted a version. That person can request a new export.
An answer in a person's own conversation that quoted team work stays.
The reviews, feedback and conversations of each person stay, and so do the teams from GitHub and GitLab.
A board that a member sent to a review of their own stays with its reviews until its 90 days end, but no page and no plugin shows it any more.
When that member asked, nobody else could read the review, so each of these boards gets a new key.
The member still finds the observations in their data export. **Delete what I sent** in the plugin does not reach these copies. On the same FigJam board, the next review starts a new list.

A server of the previous release still writes the removed tables, so none can run beside the new release.
The new release cannot show or export the deleted data. The way back is the database backup from this window, with the previous release.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.

The upgrade changes the stored practices of the kinds `team.board` and `design.board` to the kind `design.board` and the source contract 3.3.0.
Before you save a practice folder that you keep outside Hephaestus again, change it:

1. Change `kind: team.board` to `design.board`.
2. Change the source `team.work.elements` to `design.work.elements`, and remove `team.work.supporting`.
3. Set the source contract to 3.3.0.
4. In a workflow, use `design.board` in the manifest and import `board` from `@hephaestus/practice-scripts/board`.

The workspace setting `teamMentorEnabled` is now `boardReviewsEnabled`, and it keeps its value.
In a workspace where it was on, members can ask for board reviews after the upgrade, and every member who opens the board reads them. To stop new board reviews, set `boardReviewsEnabled` to `false`. Members can still read the board reviews that exist. Change API clients that use it. The refusal code `TEAM_AI_NOT_PERMITTED` is now `BOARD_REVIEWS_OFF`.
