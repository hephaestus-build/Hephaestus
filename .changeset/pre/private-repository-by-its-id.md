---
"hephaestus": patch
---

The private repository of product feedback now stays out of workspaces by its ID at GitHub, not by its name. A GitLab project with the same path no longer disappears from a workspace whose GitLab connection is disconnected, and the private repository stays out after you rename it. If its name later leads to a different repository, Hephaestus files no report there, shows **Different repository** in the product feedback settings, and fires the new alert `HephaestusPrivateRepositoryNameTaken`. It uses that repository only after an admin accepts it there. After the upgrade, Hephaestus asks GitHub for the ID every 15 minutes until it has it. Until then, `HephaestusPrivateRepositoryNotWithdrawn` fires and nothing leaves a workspace.
