---
"hephaestus": patch
---

Hephaestus now stores why the job of a review ended, and how its measurement ended, in three new columns of the database. The upgrade moves the values that are already stored.

**Operators:** Stop every role for the upgrade. Run the migration before you start the new release. A server of the previous release does not read these columns.
