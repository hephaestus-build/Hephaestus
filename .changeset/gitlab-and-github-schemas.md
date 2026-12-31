---
"hephaestus": minor
---

GitLab and GitHub keep their work in tables of their own, in the schemas `gitlab` and `github`. A merge request is now stored as a merge request, and a pull request as a pull request.

**Operators:** Stop every role for the upgrade. The migration copies stored work, and it deletes the table `activity_event`. If your own reports or scripts read the database, change the table names that the migration guide lists.
