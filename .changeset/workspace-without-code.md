---
"hephaestus": minor
---

You can create a workspace without a Git account. When GitHub or GitLab does not control membership, workspace admins can invite people with a link.

**API clients:** The workspace list and workspace details omit `accountLogin` for workspaces without Git. Check for the field before you use it.

**Operators:** Stop every role before the upgrade. Earlier versions expect each workspace to have a Git account.
