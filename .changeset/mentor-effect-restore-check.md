---
"hephaestus": patch
---

After a database restore, Hephaestus now checks each mentor reply in Slack before it sends again. A reply that is already in the DM is not posted twice, and a removal that is already done is not repeated. Outbound messages resume when every check is done.
