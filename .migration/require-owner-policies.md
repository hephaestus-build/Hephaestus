#### 🔴 Stop every role before you protect feedback card commands

- **When:** in the window
- **Action:** Take a verified backup, stop all roles, run the migration, then start all roles on the new version.

The migration enables row security on `card_command`. Older roles do not set the workspace for a command.
They cannot read or settle a pending command after the migration.
The migration keeps all rows. To return to the previous version, stop all roles and restore the backup first.
