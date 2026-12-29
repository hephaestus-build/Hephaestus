#### 🔴 Stop every role before the upgrade binds repositories to connections

- **When:** in the window, after the upgrade
- **Action:** Stop every role. Verify the database backup before the migration. Check the repository selection after the next sync.

**CAUTION** The migration removes repository monitors with no clear owner.
It also removes their branch filters, generated file filters and retry records.
It marks imports with no clear owner as removed and clears their event evidence.
It deletes activity records that it cannot assign to a connection.
A sync cannot restore those records or filters.

1. Record the selected repositories, exclusions and filters for each workspace.
2. Stop every role.
3. Back up the database.
4. Verify that you can restore the backup.
5. Run the migration.
6. Compare the counts in the migration log with your records.
7. Start the new release.
8. After the next sync, check the selected repositories and filters.

The migration clears all repository reader lists and resets sync progress.
Work stays hidden until the provider confirms access again.
A disconnected source can keep its monitors without granting access.
If several connections could own a selection, automatic discovery stays restricted.
An exclusion with no clear owner still applies to each possible owner.

To go back, stop every role and restore the verified backup.
