---
"hephaestus": minor
---

GitLab workspaces and sign-in now reject server addresses with a path. A group or subgroup needs a group ID from GitLab before Hephaestus can save the workspace as an organization.

**Operators:** Before you upgrade, check the configured and stored GitLab addresses. If an address has a path, stop the upgrade. Keep each provider ID and its links. Do not remove the path or merge provider rows. Stop every role and back up the database before the upgrade checks existing group workspaces.
