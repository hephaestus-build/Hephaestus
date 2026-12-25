#### 🔴 Stop every role before practices can be stopped

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

Plan a short off-peak stop. The migration changes no practice and no feedback.
It lets the database store a stopped practice, and an older server cannot read that state.
To go back to the previous release, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
