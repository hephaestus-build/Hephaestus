---
"hephaestus": patch
---

If another server takes over a GitLab push event, the first server now stops its work on that event at once. Before, it could continue to read merge requests from GitLab. If Hephaestus cannot store one commit of a GitLab push, it now still reads the other commits from Git. If the database fails during a read of GitHub check runs, Hephaestus now tries the event again. Before, it ignored the failure.
