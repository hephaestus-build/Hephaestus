---
"hephaestus": patch
---

A member sync from GitHub or GitLab could stop with a database deadlock while a deletion removed someone's data.
This happened when the instance admin who started the deletion was on the synced list.
A Slack message, an Outline document or a mentor run could also deadlock with a member sync or a deletion.
So could the end of a conversation turn, and linking an unclaimed account to a signed-in account.
Now one waits for the other, and both complete.
