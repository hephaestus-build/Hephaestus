#### 🔴 Stop every role before the upgrade converts stored webhook events

- **When:** before the window, in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration and start the new release.

Before the window, verify the database backup. Allow space for a second copy of the event inbox and its indexes.
The migration converts the stored events in one transaction. If it finds an unknown Hephaestus field or loses a value, it stops.
Keep the old data and report the error. To return to the previous release after the conversion, restore the backup.
