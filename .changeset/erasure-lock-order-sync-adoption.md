---
"hephaestus": patch
---

A member sync from GitHub or GitLab could stop with a database deadlock.
This happened when an instance admin on the synced list deleted another listed person at the same time.
The adoption of a GitHub installation could stop in the same way while its personal account was being deleted.
The automatic check of GitHub installations could stop in that way too.
Now one waits for the other, and each completes.
