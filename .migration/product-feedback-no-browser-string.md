#### 🔴 Stop every role before the product feedback browser column is dropped

- **When:** before the window, in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades) procedure.

The migration drops the browser string column from product feedback. The previous release reads this column when it loads a report. Keep every role stopped until the migration finishes, then start all roles on the new release.
