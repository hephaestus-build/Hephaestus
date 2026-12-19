---
"hephaestus": minor
---

The upgrade adds a database table for a future team feature. A person-data request lists and erases rows that applied to the account or match its stored identifier and login provider. A workspace purge deletes the workspace's rows. Nothing writes them yet.

**Operators:** This upgrade is a stopped upgrade. Stop every server role, run the migration, then start all roles on the new release. A server of the previous release fails a person-data request that names the new store. See *Stop every role before person-data requests list a team placement store* in the migration guide.
