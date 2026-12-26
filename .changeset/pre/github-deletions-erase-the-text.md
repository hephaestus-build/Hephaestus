---
"hephaestus": patch
---

If someone deletes an issue, a comment or a repository in GitHub, Hephaestus erases its copy at once. It does this also while an admin has the workspace suspended. The scheduled reconciliation also erases an issue, with its comments, if GitHub or GitLab itself says that the issue no longer exists. For GitLab, the token needs the role Planner or higher and the `api` scope.
