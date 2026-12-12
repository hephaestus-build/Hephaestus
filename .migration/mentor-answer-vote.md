#### 🔴 Stop every role before person-data requests list a person's votes on Hephaestus's answers

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

The release adds a person-data store: a person's Helpful or Not helpful vote on one of Hephaestus's answers to them. A person-data request records every store that it lists and erases. A server of the previous release does not know the new store, so it fails a request that a new server started, even while the store is empty. No server of the previous release may run beside the new one.
