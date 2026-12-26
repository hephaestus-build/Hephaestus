#### 🔴 Stop every role before you move the AI budgets

- **When:** in the window
- **Action:** Stop all roles. Verify the backup and apply the migration before you start the new roles.

The migration locks the workspace, AI settings, budget and usage tables.
It copies the limits and choices and counts the calls that remain from the current UTC month.
It cannot recover charges for calls that the retention job already deleted.
To return to the previous version, restore the backup from before the migration.
