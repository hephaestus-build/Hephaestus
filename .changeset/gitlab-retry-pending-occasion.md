---
"hephaestus": patch
---

GitLab merge requests can start their review when the diff base becomes available, even if GitLab sends no further webhook. If the diff base stays unavailable, the event expires at its deadline with the recorded reason.
