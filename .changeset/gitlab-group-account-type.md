---
"hephaestus": patch
---

A workspace of a GitLab group is now always stored as an organization. Before, a request to the API could store it as a personal workspace, and the erasure of a person with the same name could later rename it. The upgrade corrects workspaces that were stored wrongly.
