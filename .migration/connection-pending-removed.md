#### 🔴 Stop every role before the unfinished connections go

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

A connection is now active or disconnected. The migration Job deletes each setup that nobody finished.
If a setup has history, syncs, stored documents or an unfinished token at the provider, the Job marks it as disconnected instead.
You run no SQL.

The database then refuses the state `PENDING`, which the previous release writes when a person starts to connect a tool.
If a server of the previous release still runs, that start fails with an error and stores nothing.
The person starts again on the new release. Active connections are not affected.
A setup that a person started before the window also ends. They start it again.

To go back to the previous release, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps.
