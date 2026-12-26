#### 🔴 Stop every role before the server takes over the checks on review results

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The server checks the team and the scanned files before it writes a review or a result.
The previous release relied on database triggers for these checks.
To return to the previous release, restore the backup from before the upgrade.
