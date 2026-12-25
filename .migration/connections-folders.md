#### 🔴 Stop every role before the connection classes move

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

This release moves the server classes for connections, and some for work items and workspaces, to new packages.
The migration Job changes three event names and three listener names in the saved deliveries of the `event_publication` table by itself. You run no SQL.

If the new release does not start, keep every role stopped, correct the cause and start it again. The renames can stay.
To go back to the previous release, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not undo the renames.

Logger names change with the packages. A log level setting or a log search with an old package name no longer matches.
The class name at the end of a logger name stays the same.

Do not keep a server of the previous release running after the migration. It writes deliveries with the old names.
The new release cannot read these names, so it never delivers them.
Then the cleanup after a disconnected provider or a changed credential can stay pending.
The alert `HephaestusEventPublicationsOverdue` then fires for the listeners with the old names.
