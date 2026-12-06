#### 🔴 Stop every role before Slack personal context grants are stored

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

The migration creates the `slack_personal_context_grant` table, and the release adds it to the person-data stores that an erasure names. A server of the previous release fails an erasure request that names a store it does not know. The migration changes no stored value.
