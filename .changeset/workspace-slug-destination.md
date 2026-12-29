---
"hephaestus": minor
---

The upgrade deletes the copy of the destination address in each workspace rename record.
It keeps the previous addresses and the time of each rename.
Links to previous addresses still go to the current workspace address.

**Operators:** Stop every role and verify the database backup before the migration. Start all roles on the new release.
