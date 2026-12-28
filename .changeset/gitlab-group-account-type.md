---
"hephaestus": patch
---

A workspace of a GitLab group is now always stored as an organization. Before, a request to the API could store it as a personal workspace. The erasure of a person with the same name could then rename it. The upgrade corrects the workspaces that were stored wrongly, except one whose name an erasure already replaced.
