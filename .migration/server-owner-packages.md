#### 🔴 Stop every role before the server packages move

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

This release moves almost every server class to a new package.
The migration Job changes the class names in the saved deliveries of the `event_publication` table by itself. You run no SQL.
It also converts each unfinished request to read what the server missed during a connection problem.

The server is down from phase 1 until phase 3 is ready. Plan the window from these parts:

- **Stop:** Running work can finish first. This takes at most `server.drainTimeoutSeconds` plus 2 minutes: 32 minutes by default, and 12 minutes in the `small` profile.
- **Restore point:** The time depends on the size of your database. Measure it in the rehearsal.
- **Migration:** The Job updates one table for this move.
  In our test, 10,000 saved deliveries took less than one second, and 1,000,000 took about three minutes.
  The bundled PostgreSQL usually restarts once, because each release builds its image again.
- **Start:** A server has up to 12 minutes to become ready.

If the new release does not start, keep every role stopped, correct the cause and start it again. The renames can stay.
To go back to the previous release, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not undo the renames.

Logger names change with the packages. A log level setting or a log search with an old package name no longer matches.
The class name at the end of a logger name stays the same.

Do not keep a server of the previous release running after the migration. It writes deliveries with the old names.
The new release cannot read these names, so it never delivers them.
Then a review can fail to start, a notification email can stay unsent, and the cleanup after a disconnected provider can stay pending.
The alert `HephaestusEventPublicationsOverdue` then fires for the listeners with the old names.
