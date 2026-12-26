#### 🔴 Stop every role before weekly digests become ordinary messages

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup and run the migration. Start all roles on the new version.

The server can no longer store a weekly digest or start a digest run.
The migration ends waiting and active digest runs without sending a message. It removes the list of feedback from each digest.
Earlier messages keep their dates and retention periods. A prepared download that contains a digest expires.
To recover the lists or return to the previous version, restore the backup.
