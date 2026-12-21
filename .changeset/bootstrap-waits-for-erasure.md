---
"hephaestus": patch
---

The creation of the default workspace and an erasure of its token's owner at the same time no longer end in a database deadlock. If the erasure is first, Hephaestus does not create the workspace and asks for the token of another account.
