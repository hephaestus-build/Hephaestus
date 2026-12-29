#### 🔴 Stop every role before support shares and the half-years of Hephaestus in numbers go

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

The migration deletes the tables `support_share` and `usage_release`.
It also deletes the column `public_usage_withdrawn` of `public_usage_policy`, and the column `not_employer` of `operator_statement`.
You run no SQL. The switch of **Hephaestus in numbers** keeps its value.

Do not keep a server of the previous release running after the migration. It cannot read these tables and columns.

The upgrade deletes each withdrawal of a figure or a half-year from **Hephaestus in numbers**.
If the page is on, it shows three exact totals of the instance to anyone after the upgrade: workspaces, developers whose work was reviewed, and reviewed work.
While fewer than 5 developers had their work reviewed, the page shows no figure.
A total also counts what you withdrew earlier. You can no longer withdraw a single figure.

If a withdrawn figure must stay out of the public page, turn the page off before the upgrade:

1. Open **Instance administration → Instance settings**.
2. Under **Hephaestus in numbers**, turn off **Publish Hephaestus in numbers**.
   After an admin saved a choice, the chart value `config.publicUsage.enabled` alone does not turn off the page.
3. Check that `GET /api/public/usage` answers 404 without sign-in. A shared cache can keep an earlier response for 5 minutes.

The page then stays off after the upgrade, until an instance admin turns it on.

Before the upgrade, check your statement or works agreement.
If it says workspace admins cannot see any of the following facts, correct it:

- A review reason can show that an AI choice stopped the review.
- It can also show that consent to read the work was missing.
- Workspace admins can see who opted out of Slack message use.

The review reason gives no name, but an admin who knows the work can often tell whose choice it was.

**To go back.** Restore the database from the restore point of this window before you start the previous release.
