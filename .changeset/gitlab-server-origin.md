---
"hephaestus": minor
---

GitLab workspaces and sign-in now reject server addresses with a path. A group or subgroup needs a group ID from GitLab before Hephaestus can save the workspace as an organization.

**Operators:** Before the upgrade, check the configured and stored GitLab addresses. Use the root of the host. Stop the old servers before the upgrade checks existing group workspaces. If two paths share a host, keep their data separate.
