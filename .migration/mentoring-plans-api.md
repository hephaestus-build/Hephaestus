#### 🔴 Stop every role before erasure starts deleting people from Mentoring Plans

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

This release adds the person-data store `mentoring_plan_person`.
A server of the previous release cannot process an erasure request that names this store.
Keep all roles on the same release.
