---
"hephaestus": patch
---

A repository that an admin adds by hand now also gets its first sync if another sync of the workspace runs. It waits until that one ends. If Hephaestus still has a copy of a deleted or renamed repository under the same name, the added one takes the name. If the workspace still has the old one, an admin removes it before they add the new one. In another workspace that has the old one, the old one then shows its GitHub or GitLab ID at the end of its name, such as `acme/api~12345`. The next sync gives a renamed repository its present name. A deleted one keeps the name with the ID until it is removed from the workspace.
