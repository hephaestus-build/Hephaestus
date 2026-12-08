---
"hephaestus": patch
---

After a database restore, Hephaestus now checks each mentor reply in Slack before it sends again. A reply that is already in the DM is not posted twice, and a removal that is already done is not repeated. Before, a restore with a mentor reply in progress held every outbound message until the restore was undone.
