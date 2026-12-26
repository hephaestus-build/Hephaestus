#### 🔴 Stop every role before silent mode moves

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

The migration moves silent mode from the instance settings to a table of its own.
It keeps the state, the reason, the time and the admin. If silent mode is off, it stays off.
An older server cannot read silent mode after the migration.
To go back, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.

If a script reads silent mode, change its request and its field names after the upgrade:

| Before | After |
| --- | --- |
| `GET /api/admin/settings` | `GET /api/admin/settings/silent-mode` |
| `silentModeEngaged` | `engaged` |
| `silentModeReason` | `reason` |
| `silentModeChangedAt` | `changedAt` |
| `silentModeChangedByAccountId` | `changedByAccountId` |

If you restore a backup on this release or a later one, use `restore-clone-lockdown.sql` from the chart of the release that you upgrade to.
The file of an earlier release stops with an error after this migration.
