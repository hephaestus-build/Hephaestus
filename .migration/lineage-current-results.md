#### 🔴 Stop every role before current observations follow their setup

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

The migration lets each review setup hold its own current observation of a practice, work and person. A server of the previous release ends any other open observation of the same practice, work and person, so it would end a setup's observation. It also fails when it reads two open observations of one practice, work and person. The migration rebuilds one index of the `result` table while every role is stopped. It changes no stored value except the new lineage column.
