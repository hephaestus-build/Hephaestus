#### 🔴 Stop every role before queued feedback edits end

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

The migration ends pending edits and keeps the addresses of earlier comments for removal. It makes no calls to the Git provider.
After a restore, Hephaestus can recover a comment’s address from its marker. It leaves the comment’s words on the provider.

To go back, restore the verified backup before you start the previous release.
