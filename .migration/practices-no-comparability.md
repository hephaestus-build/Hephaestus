#### 🔴 Stop every role before practice version identity is removed

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The upgrade drops the growth point table and the portable identity and comparability class of each practice version.
The previous server cannot run on the new schema, because it still writes these columns.
To return to the previous release, restore the pre-upgrade backup and follow the erasure recovery procedure before you reopen access.
