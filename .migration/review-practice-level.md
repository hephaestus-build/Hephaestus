#### 🔴 Stop every role before each practice of a review stores its level

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

The migration stores whether each practice of a review reviews the reviewed work itself or each of its files. It fills the value for every existing review from its kind: a scan reviews files, and any other review the work itself. No review reads differently after the upgrade. A server of the previous release records reviews without the value, which the new schema refuses, so no server of the previous release may run beside the new one.

This release already stops every role for other migrations, such as *Stop every role before current observations follow their setup*. This migration runs in the same stop and adds no second one.
