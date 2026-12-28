#### 🔴 Stop every role before practice sending moves out of groups

- **When:** before the window, in the window
- **Action:** Verify a database backup, then stop every role before the migration.

Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). The old release reads group columns that the migration removes.

The migration copies the applicable group mode and limits on posting into each practice. It compares all delivery rules before and after the change. It stops if any rule differs.

Restore the matching backup to return to the previous release. Rolling back the change set restores empty group overrides, keeps the copied practice settings, and sets practices that still need a sending decision to Off.
