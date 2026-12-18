---
"hephaestus": patch
---

A member sync from GitHub or GitLab could stop with a database deadlock when a listed person was being deleted at the same time.
An instance admin's adoption of a GitHub installation could stop in the same way when its personal account was being deleted.
Now one waits for the other, and each completes.
