---
"hephaestus": minor
---

The upgrade deletes the copy of the destination address in each workspace rename record.
It keeps the previous addresses and the time of each rename.
The API still redirects members who use a previous workspace address to the current one.

**Operators:** Stop every role and verify the database backup before the migration. Start all roles on the new release.
