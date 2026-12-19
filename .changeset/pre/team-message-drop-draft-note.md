---
"hephaestus": patch
---

The database no longer holds a column for a decision note that Hephaestus drafts. The mentor drafts none, and no release stored a value in that column.

**Operators:** this release needs a [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). It drops the column without the release in between that a rolling upgrade needs.
