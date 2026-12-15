---
"hephaestus": patch
---

GitLab feedback is no longer posted on a different merge request that took the reviewed request's number.
Before it writes, Hephaestus checks that the number still names the reviewed merge request.
If GitLab holds another request there, the reviewed request was deleted, and the feedback is withheld as "item gone".
