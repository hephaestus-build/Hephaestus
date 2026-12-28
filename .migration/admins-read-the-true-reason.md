#### 🔴 Stop every role before support shares and the half-years of Hephaestus in numbers go

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

The migration deletes the tables `support_share` and `usage_release`.
It also deletes the column `public_usage_withdrawn` of `public_usage_policy`, and the column `not_employer` of `operator_statement`.
You run no SQL. The switch of **Hephaestus in numbers** keeps its value.

Do not keep a server of the previous release running after the migration. It cannot read these tables and columns.

If **Hephaestus in numbers** is on, the page shows the current totals after the upgrade, also of a figure that you withdrew earlier.
To show none, turn the page off before the upgrade.

If your statement or your works agreement says that admins cannot read who turned AI off or who opted out in Slack, correct it before the upgrade.

**To go back.** Restore the database from the restore point of this window before you start the previous release.
