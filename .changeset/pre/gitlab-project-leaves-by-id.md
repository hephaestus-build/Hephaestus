---
"hephaestus": patch
---

Hephaestus now asks GitLab for the group and the project by their IDs before it stops monitoring a project that was moved to another group. If GitLab does not list a project, the workspace shows it as unavailable, as it does after a sync. A deleted project is still removed.
