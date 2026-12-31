---
"hephaestus": minor
---

If several connections of a workspace read the same repository, a pull request or an issue is stored one time and appears one time. The work stays until the last connection that reads it ends. A repository or an Outline document that no connection reads any more keeps its history, but it stays ended. If you connect it again, it starts new, so its open pull requests can get a second review and a second comment. The upgrade writes the number of these repositories and documents to the log of the migration. If the upgrade finds two stored entries for the same work, it stops and changes nothing.

**Operators:** Stop every role and verify the database backup before the upgrade. Then start every role on the new release. A server of the previous release cannot read the stored work after the migration.
