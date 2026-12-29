#### 🔴 Stop every role before the upgrade binds repositories to connections

- **When:** in the window, after the upgrade
- **Action:** Stop every role. Verify the database backup before the migration. Check the repository selection after the next sync.

**CAUTION** The migration removes each repository monitor that has no clear owner.
It also removes the branch filters and reader lists of those monitors.
The next sync can find eligible repositories again, but it cannot recover a manual choice or a branch filter.

1. Stop every role.
2. Back up the database.
3. Verify that you can restore the backup.
4. Run the migration.
5. Start the new release.
6. After the next sync, check the selected repositories and branch filters.

If the migration cannot verify access, the work and its counts stay hidden until the sync lists the readers again.
A disconnected source keeps its monitors, but they grant no access.
To go back, restore the verified backup.
