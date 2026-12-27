#### 🔴 Stop every role before the server moves review decisions

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration copies the review decision of each item event into a separate table.
It keeps the time of the next check for each waiting review.
An old server can start a second review of the same event.
To return to the previous release, restore the backup from before the upgrade.
