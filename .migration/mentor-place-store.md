#### 🔴 Stop every role before person-data requests list the mentor's places and messages

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

The release adds two person-data stores: the places where a person talks to the mentor, and the messages that have no other home. A person-data request records every store that it lists and erases. A server of the previous release does not know the two new stores, so it fails a request that a new server started, even while the stores are empty. No server of the previous release may run beside the new one.
