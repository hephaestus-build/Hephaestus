#### 🔴 Stop every role before the unused advice tables go

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration drops five empty tables that held lasting advice to one person. No release wrote to them.
It also removes the names of these tables from every person-data request, so an open request continues on the new release.
A server of the previous release still expects the tables, so none can run beside the new release.

If you set `hephaestus.practices.advice.writable-workspace-ids` or `hephaestus.practices.advice.allow-without-erasure-listener`, remove it. The new release does not read it.

The migration first checks that no advice is stored.
If one of the five tables has a row, the upgrade stops before its first step and does not change the database.
You do not have to restore a backup. Start the previous release again.
If the same window also upgraded PostgreSQL to 19, follow [Return to PostgreSQL 18](https://docs.hephaestus.build/admin/upgrade#return-to-postgresql-18) before you start the previous release.
Each row of the other four tables belongs to a row of `practice_advice`. Count those rows in the application database:

```sql
SELECT workspace_id, count(*) FROM practice_advice GROUP BY workspace_id;
```

These rows are about people, and something other than Hephaestus stored them.
If the rows can go, delete them, and start the upgrade again:

```sql
DELETE FROM practice_advice;
```

This also deletes the texts, the references and the receipts of that advice.

To go back to the previous release after the migration ran, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
