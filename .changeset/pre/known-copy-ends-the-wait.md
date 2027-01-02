---
"hephaestus": patch
---

A comment that reached GitHub or GitLab no longer blocks later comments on the same pull request or merge request when Hephaestus stops after it recorded the comment. Before, Hephaestus knew that the comment was there and still waited for proof, and **Check delivery** was not available. A comment already in that state before this update stays there, and the runbook row of `HephaestusWorkCopyLaneBlocked` says what to do.
