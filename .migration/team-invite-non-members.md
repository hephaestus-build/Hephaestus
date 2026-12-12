#### 🔴 Stop every role before team project join links refuse removed people

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

The migration creates the `team_join_block` table: when an admin removed a person from a workspace or from a team project, and nothing else. It changes no stored value. The release adds the table to the person-data stores that a person-data request lists and erases. A server of the previous release does not know the new store, so it fails a request that a new server started, even while the store is empty. No server of the previous release may run beside the new one.
