#### 🔴 Stop every role before erasure starts deleting people from Mentoring Plans

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

This release adds the person-data stores `mentoring_plan_person` and `mentoring_plan_person_milestone`.
A server of the previous release cannot process an erasure request that names one of these stores.
Keep all roles on the same release.
