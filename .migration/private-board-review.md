#### 🔴 Stop every role before the store for private reviews is added

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

Plan a short off-peak stop. The migration adds two tables for work that a member captures for a private review.
An older server does not know them and would fail an erasure request that names them.
The migration also gives team items and captured work one shared sequence for their ids.
To return to the previous release after a member captured work, restore the verified database backup from before the migration.
