---
"hephaestus": minor
---

After a database restore, Hephaestus applies each erasure to the organization that recorded it.
Use [manifest version 1](https://docs.hephaestus.build/admin/erasure-recovery#write-the-manifest) with the organization ID of each fact.
If the backup does not contain an organization and the journal has no record of its erasure, recovery stops and gives the organization ID.
After a restore, Hephaestus holds outgoing actions until all organizations finish their checks.
