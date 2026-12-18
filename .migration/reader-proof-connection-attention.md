#### 🔴 Stop every role before repository reader proofs record connection problems

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

Older servers cannot read the new reasons for failed proofs.
The migration ends the proofs of repositories whose connection already blocks sync.
It keeps the connection alert and the time of the next availability check.
After you repair the connection, an unavailable repository stays failed until the provider confirms access.
