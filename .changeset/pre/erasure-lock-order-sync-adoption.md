---
"hephaestus": patch
---

A member sync from GitHub or GitLab, or an instance admin's deletion of a person, could stop with a database deadlock.
This happened when the admin was on the synced list with that person, and both ran at the same time.
The adoption of a GitHub installation could stop in the same way while its personal account was being deleted.
A new GitHub installation, from a webhook or from the automatic check, could stop in that way too.
Now one waits for the other, and each completes.
