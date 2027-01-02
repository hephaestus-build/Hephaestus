---
"hephaestus": patch
---

Two instance admins who disable or delete the last two login providers at the same moment no longer lock everyone out: the second change is refused. The dialog that deletes a login provider now says that the next start of the server can add the provider again if the server configuration still sets it.
