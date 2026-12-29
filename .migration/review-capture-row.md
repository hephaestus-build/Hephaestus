#### 🔴 Stop every role before you migrate practice reviews

- **When:** in the window
- **Action:** Follow the [stopped upgrade procedure](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role before migration.

When a review ends, the server removes its recorded index.
For ended reviews, the migration deletes the file list and the list of texts that a review could cite.
These lists contain file paths, commits and digests. They contain no file contents.
The migration also deletes the list of places that the capture had no permission to read.
The state and reason of each source and the quotes in each result stay.
Only a database backup can restore the deleted lists.

An open attempt can resume from its recorded copy.
The migration counts open jobs whose current copy has no `INDEX.json` and leaves these jobs unchanged.
An attempt that cannot verify its copy stops with a capture failure.
To go back, restore the verified database backup from before the upgrade.
