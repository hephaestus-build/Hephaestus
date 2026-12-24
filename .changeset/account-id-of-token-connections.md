---
"hephaestus": patch
---

A connection with a GitHub token that is older than this version now stores the ID of its organization at the next sync of the members. If the organization gets a new name later, **Reconnect GitHub** finds it by that ID.

The export and the erasure of a person now find their personal workspace by the ID of the GitHub account that a connection with a token stores, also after the account got a new name. They leave out a workspace with the same name if its connection stores the ID of another account. Without a stored ID, the name still decides. When a personal workspace is purged after its person was erased, Hephaestus now also removes the name and the account ID from connections that came after the request.
