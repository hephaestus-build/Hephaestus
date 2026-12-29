#### 🔴 Stop every role before the review listener changes

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration Job changes the listener name in pending deliveries of completed reviews in `event_publication`.
It leaves completed deliveries unchanged. You run no SQL.

An older server that runs after the migration can save deliveries with the old listener name.
The new release cannot deliver them. Slack can then offer a thread for review again.

If the new release fails to start, keep every role stopped, correct the cause and start the new release again.
To return to the previous release, restore the database from the restore point of this window first.
An image or Helm rollback does not restore the listener names.
See [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails).
