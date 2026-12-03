#### 🔴 Stop every role before exports leave out answers that an erasure will remove

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

The migration expires the ready data exports that can hold answers which an erasure in progress will remove. A server of the previous release does not leave those answers out. If it runs beside the new release, it can publish such an export again after the migration expired it. The person could then download that export until it expires.
