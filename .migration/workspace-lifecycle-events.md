#### 🔴 Stop every role before the event of a resumed workspace gets its new name

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration Job changes the event name in the saved deliveries of resumed workspaces in `event_publication`.
You run no SQL.

An older server that runs after the migration can save a delivery with the old event name.
The new release cannot deliver it, and the row stays in `event_publication`.
The workspace can miss a sync. The hourly check still updates the notices of the workspace.

If the new release fails to start, keep every role stopped, correct the cause and start the new release again.
To return to the previous release, restore the database from the restore point of this window first.
An image or Helm rollback does not restore the event name.
See [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails).
