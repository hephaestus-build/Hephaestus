---
"hephaestus": minor
---

GitLab and GitHub keep their work in tables of their own, in the schemas `gitlab` and `github`. A merge request is now stored as a merge request, and a pull request as a pull request.

Two things are missing for GitLab after the upgrade, until a sync reads them again. Issues and merge requests that no sync ever read completely are not in the lists. Comments that somebody edited have no author, so the comment counts are lower. Some of this work stays incomplete: the work of a project that is not connected, until you connect it again, and work that was deleted in GitLab.

If you review only selected repositories, select a stopped GitLab project again after it comes back. Until then, no practice review runs for it.

**Operators:** Stop every role for the upgrade. The migration copies stored work, and it deletes the table `activity_event`. If your own reports or scripts read the database, change the table names that the migration guide lists.
