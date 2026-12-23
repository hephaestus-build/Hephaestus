#### 🔴 Stop every role before practices can be stopped

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

Plan a short off-peak stop. The migration changes no practice and no feedback.
It lets the database store a stopped practice, and an older server cannot read that state.
To return to the previous release, first resume each stopped practice. If feedback ended with the reason `PRACTICE_STOPPED`, restore the verified database backup from before the migration instead.
