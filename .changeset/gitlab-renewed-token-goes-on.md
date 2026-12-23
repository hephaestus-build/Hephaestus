---
"hephaestus": patch
---

If Hephaestus renews a GitLab token while it imports the old issues of a project, the import keeps its place in the merge requests. The check for deleted comments also goes on after a renewal. If a renewal stops the repair of the history that an admin started, the job now ends with a warning.
