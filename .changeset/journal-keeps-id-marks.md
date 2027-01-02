---
"hephaestus": patch
---

The privacy journal now stores the highest ID of each sequence with each new fact in the database and in the journal bucket.
After a restore, copy these values into the recovery manifest so that new records do not reuse those IDs.
If you have only the journal event of a fact, use the values from the event.
