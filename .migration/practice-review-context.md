#### 🔴 Stop every role to update practice review digests

- **When:** in the window
- **Action:** Stop every role, back up the database, run the migration and start only the new release.

The migration updates the stored digest of each practice version.
The previous server lets a client change the practice name and the reason directly.
Keep that server stopped so that each edit follows the same approval rule.
Existing practice versions and growth points keep their original comparability classes.
New versions use separate classes, even for bundled practices.
An earlier result can become stale if its practice name or reason differs from the current version.
To return to the previous release after new writes, restore the backup from before the migration.
