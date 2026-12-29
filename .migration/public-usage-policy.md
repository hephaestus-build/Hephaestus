#### 🔴 Stop every role before the last instance settings get their own table

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

The migration renames the table `instance_settings` to `public_usage_policy`. You run no SQL.
The switch of **Hephaestus in numbers** and its withdrawals stay the same.
The migration also removes the table `release_start`. No release from `1.0.0-rc.31` on writes or reads it.

Do not keep a server of the previous release running after the migration. It cannot read the switch.

**If you restore a backup.** Use the restore files of the release that you install. This release closes the public pages in a backup from before and from after this migration.
The file `restore-close-public-pages.sql` of an earlier release stops with an error on the new table and changes nothing.

**To go back.** Restore the database from the restore point of this window before you start the previous release.
