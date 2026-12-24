---
"hephaestus": patch
---

A GitHub repository that an admin adds by hand now also gets its first sync if another sync of the workspace runs. It waits until that one ends. If Hephaestus still has a copy of a deleted or renamed repository under the same name, the repository that has the name now takes it. This also applies to the repositories that the GitHub App lists. If a workspace still has the old one under that name, an admin removes it before they add the new one by hand. In another workspace that has the old one, the old one then shows its GitHub or GitLab ID at the end of its name, such as `acme/api~12345`. The next sync gives a renamed repository its present name. A deleted one keeps the name with the ID until it is removed from the workspace.
