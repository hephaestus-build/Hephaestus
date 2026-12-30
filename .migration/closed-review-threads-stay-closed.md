#### 🔴 Stop every role before review threads stay closed

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

The migration ends waiting requests to reopen GitHub and GitLab review threads. It makes no calls to either service. Requests to resolve review threads can still run after the upgrade.

To go back, restore the verified backup before you start the previous release.
