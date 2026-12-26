#### 🔴 Stop every role before practice trials get their own review kind

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration gives existing trials the review kind `TRIAL`.
The previous server cannot read this kind.
To return to the previous release, restore the backup from before the upgrade.
