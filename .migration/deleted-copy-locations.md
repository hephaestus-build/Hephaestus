#### 🔴 Stop every role before erasure starts listing copies of deleted feedback

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

This release adds the person-data store `feedback_copy_location`.
A server of the previous release cannot process an erasure request that names this store.
Its retention job can also delete feedback without keeping the location of each posted copy.
Keep all roles on the same release.
