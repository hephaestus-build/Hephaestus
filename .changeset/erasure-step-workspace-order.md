---
"hephaestus": patch
---

A member sync from GitHub or GitLab could stop with a database deadlock while a deletion removed someone's data.
This happened when the instance admin who started the deletion was on the synced list.
Now one waits for the other, and both complete.
