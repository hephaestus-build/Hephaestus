#### 🔴 Stop every role before the first private GitHub reader listing

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration changes how the database records repository access. The new release stores GitHub user IDs for private repositories. An older server cannot export or erase these records. Keep all older roles stopped when the new release starts.
