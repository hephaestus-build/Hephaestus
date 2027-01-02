---
"hephaestus": patch
---

The privacy journal now stores the highest ID of each sequence with each new fact in the database and in the journal bucket.
After a restore, copy these values into the recovery manifest so that new records do not reuse those IDs.
For older facts, use the values from the journal event.
