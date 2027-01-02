---
"hephaestus": patch
---

Hephaestus now stores each problem of a connection in one new column of the database. The upgrade moves the problems that are already stored.

**Operators:** Stop every role for the upgrade. Run the migration before you start the new release. A server of the previous release cannot read or write connections after it.
