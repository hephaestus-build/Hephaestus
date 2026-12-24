#### 🔴 Stop every role before teams refer to their organization by ID

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

This release stores each team with the ID of its GitHub organization or GitLab group. Earlier releases stored the name.
The migration Job sets the ID and removes the stored name. You run no SQL.

The Job sets the ID only when the stored data shows which organization a team belongs to.
Each other team is missing from its workspace until the next team sync finds it. Its settings stay.
If no sync finds a team in the 30 days after the upgrade, a daily job deletes it.
The job waits longer when a workspace with settings for the team has not finished a team sync since the upgrade.

Do not keep a server of the previous release running after the migration. It reads and writes the column that the Job removed.

**To go back.** The previous release needs the names that the Job removed. Restore the database from the restore point first.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not bring the names back.
