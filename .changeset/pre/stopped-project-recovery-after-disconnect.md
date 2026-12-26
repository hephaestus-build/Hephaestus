---
"hephaestus": patch
---

After a database restore, erasure recovery now stops a GitLab project again when the workspace disconnected GitLab later.
Before, recovery lost the stop and still reported success, and a new connection then followed the project again.
Recovery now also counts a project that it cannot stop because no GitLab connection names its server.
