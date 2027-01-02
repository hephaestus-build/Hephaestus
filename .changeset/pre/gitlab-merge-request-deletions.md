---
"hephaestus": patch
---

If someone deletes a merge request in GitLab, the scheduled reconciliation erases its copy, with its comments, reviews and diff comments. It does this only if GitLab itself says that the merge request no longer exists. The token needs the role Reporter or higher and the `api` scope.
