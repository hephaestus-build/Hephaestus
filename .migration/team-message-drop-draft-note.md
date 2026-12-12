#### 🔴 Stop every role before the unused decision note column goes

- **When:** in the window
- **Action:** Follow [Stopped schema upgrades](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades).

The migration drops the unused `draft_note` column of the team messages, and the same release stops mapping it. A rolling upgrade needs a release between those two steps, which this change does not have. No release stored a value in the column, so no note is lost.
