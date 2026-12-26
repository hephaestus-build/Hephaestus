---
"hephaestus": patch
---

One repository review that cannot go on no longer stops the repository reviews of all other workspaces.
This happened when a workspace removed a repository while its review waited or ran.
Hephaestus now ends the review of a repository that stays removed. Usually it ends as cancelled.
