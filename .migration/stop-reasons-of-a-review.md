#### 🔴 Stop every role before the upgrade to new reasons of a review

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

The migration adds five reasons to the check on `review`. It reads each row of that table one time, and other writes can continue.
The previous server cannot read the new reasons.
The rollback stops before it changes anything if a record has a new reason. Then restore the verified backup from before the upgrade.
