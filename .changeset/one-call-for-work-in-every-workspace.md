---
"hephaestus": patch
---

When you open a pull request, merge request or issue, your Hephaestus server now finds which of your workspaces know it. It looks only in team workspaces that are connected to GitHub or GitLab and where you are an active member. If it cannot read one of them, the browser extension names that workspace and shows what the others know, and it never picks another workspace in place of the one you chose. If no other workspace knows the work, it says that it could not ask, not that no workspace follows the work. If it finds the work but cannot read your review status, it says so. Operators get a `HephaestusWorkLookupFailing` alert when these reads keep failing. This version of the extension needs a server of this release. On an older server it says that the server is too old.
