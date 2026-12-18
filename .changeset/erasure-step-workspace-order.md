---
"hephaestus": patch
---

A member sync from GitHub or GitLab could stop with a database deadlock while a deletion removed someone's data.
This happened when the instance admin who started the deletion was on the synced list.
Linking an unclaimed account to a signed-in account could also deadlock with a member sync.
Now one waits for the other, and both complete.
