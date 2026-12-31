#### 🔴 Stop every role before the tables of GitLab and GitHub move

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

GitLab and GitHub no longer share tables. The migration puts their work into the schemas `gitlab` and `github`.
It copies the rows of GitLab and the pull requests of GitHub, so its time grows with the stored work. You run no SQL.
A server of the previous release does not know the new tables, so it cannot work on the new database.

The migration deletes the table `public.activity_event`. It held a second copy of facts from the tools, and nothing takes its place.

**GitLab after the upgrade.** The migration cannot prove who wrote some stored work, and it does not guess.
Issues and merge requests that no sync ever read completely are not in the lists. Comments that somebody edited have no author and no text, and activity does not count them.
The migration marks this work, and the syncs after the upgrade read it again. Work and comments of an erased person stay erased.
Hephaestus cannot read some of this work again: the work of a project that is not connected, and an item or a comment that was deleted in GitLab.
Such an item stays without its author, title and text, and such a comment without its author and text.
To complete the work of a project, connect the project again, before or after the upgrade. The next sync then reads it.
While marked work waits, the sync job shows the warning "GitLab items that the next sync must read again" with the number of items.
Each sync asks GitLab once for all marked work. If GitLab does not answer, the rest waits for the next sync. To start a sync at once, select **Sync now** on the GitLab page of the workspace.
If the number does not fall, read the error of the sync job and correct its cause, such as a token that GitLab refuses. Then start the sync again. The marks stay until a sync reads the work.

If you have your own reports or scripts on the database, change these names in them:

| Before                                    | GitHub                               | GitLab                                |
| ----------------------------------------- | ------------------------------------ | ------------------------------------- |
| `public.repository`                       | `github.repository`                  | `gitlab.project`                      |
| `public.repository_to_monitor`            | `github.connected_repository`        | `gitlab.connected_project`            |
| `public.stopped_repository`               | `github.stopped_repository`          | `gitlab.stopped_project`              |
| `public.resource_reader`                  | `github.repository_access`           | `gitlab.project_access`               |
| `public.repository_collaborator`          | `github.repository_collaborator`     | `gitlab.project_member`               |
| `public.repository_proof`                 | `github.repository_proof`            | `gitlab.project_proof`                |
| `public.issue`, for an issue              | `github.issue`                       | `gitlab.issue`                        |
| `public.issue`, for a pull request        | `github.pull_request`                | `gitlab.merge_request`                |
| `public.issue_comment`                    | `github.comment`                     | `gitlab.note`                         |
| `public.pull_request_review`              | `github.review`                      | `gitlab.approval`                     |
| `public.pull_request_review_thread`       | `github.review_thread`               | `gitlab.discussion`                   |
| `public.pull_request_review_comment`      | `github.review_comment`              | `gitlab.note`                         |
| `public.pull_request_requested_reviewers` | `github.requested_reviewer`          | `gitlab.reviewer`                     |
| `public.pull_request_requested_team`      | `github.requested_team`              | —                                     |
| `public.pull_request_closing_issue`       | `github.pull_request_closing_issue`  | `gitlab.merge_request_closing_issue`  |
| `public.commit_pull_request`              | `github.pull_request_commit`         | `gitlab.merge_request_commit`         |
| `public.issue_assignee`                   | `github.issue_assignee`              | `gitlab.issue_assignee`               |
| `public.issue_label`                      | `github.issue_label`                 | `gitlab.issue_label`                  |
| `public.issue_blocking`                   | `github.issue_blocking`              | `gitlab.issue_blocking`               |
| `public.label`                            | `github.label`                       | `gitlab.label`                        |
| `public.milestone`                        | `github.milestone`                   | `gitlab.milestone`                    |
| `public.deleted_item`                     | `github.deleted_item`                | `gitlab.deleted_item`                 |
| `public.organization`                     | `github.organization`                | `gitlab.group`                        |
| `public.organization_membership`          | `github.organization_member`         | `gitlab.group_member`                 |
| `public.team`                             | `github.team`                        | `gitlab.group`                        |
| `public.team_membership`                  | `github.team_member`                 | `gitlab.group_member`                 |
| `public.team_repository_permission`       | `github.team_repository`             | —                                     |
| `public.workspace_organization`           | `github.workspace_organization`      | `gitlab.workspace_group`              |
| `public.workspace_team_settings`          | `github.workspace_team`              | `gitlab.workspace_group_settings`     |
| `public.github_installation`              | `github.installation`                | —                                     |
| `public.gitlab_item_retry`                | —                                    | `gitlab.item_retry`                   |

The assignees and labels of a pull request have tables of their own too, such as `github.pull_request_label` and `gitlab.merge_request_label`.
A role of your own that reads these tables also needs `USAGE` on the schemas `gitlab` and `github`.

The role `hephaestus_app` gets `USAGE` on both schemas, and it cannot create objects in them.

**Diagnosis login.** Do nothing if you did not create the login `hephaestus_reader`. Its queries on `public.issue` fail after the upgrade.
Run [`database-reader.sh`](https://docs.hephaestus.build/admin/monitoring#give-read-access-for-diagnosis) of the new release again. Then the login reads the states of issues, pull requests and merge requests in the new tables.

Receipts and the recovery journal keep the names that they used before, such as `repository` for the marks of an earlier release.

To go back to the previous release after the migration, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not bring the old tables back.
