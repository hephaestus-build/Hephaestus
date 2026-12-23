#### 🔴 Stop every role before the stopped GitLab projects move

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

This release stores the stopped GitLab projects with the workspace. Earlier releases stored them in the settings of the GitLab connection.
The migration Job moves each stopped project by itself. You run no SQL.
It deletes the stopped projects of workspaces that were purged earlier. It makes no call to GitLab.

Do not keep a server of the previous release running after the migration.
It does not know the new place of the stopped projects.

**To go back.** The previous release cannot read the stopped projects in their new place. Restore the database from the restore point first.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not move the stopped projects back.
