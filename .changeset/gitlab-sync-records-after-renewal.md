---
"hephaestus": patch
---

Hephaestus can renew a GitLab token during a sync. The sync now records its place in the issues and merge requests that it starts to read after that. The next sync does not start these again. The check for deleted merge requests also goes on after a renewal. The sync of the teams starts again with the new token.
