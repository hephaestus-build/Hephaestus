---
"hephaestus": patch
---

If Hephaestus renews a GitLab token during the import of a project's history, the import keeps its place in the merge requests. The check for deleted comments also goes on. Before, the next sync repeated both.
