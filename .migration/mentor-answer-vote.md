#### 🔴 Stop every role before the unused mentor tables go

- **When:** in the window
- **Action:** Follow [Stopped schema upgrades](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades) to stop the server, run the migration and start the new release.

The previous release still reads the two tables that the migration drops: the mentor answer votes and the check-in occurrences. It must stay stopped until the migration ends.
The migration also removes those tables' steps from every person-data request.
An open erasure then continues on the new release. To finish a failed erasure, an administrator selects **Resume erasure** on it.
The migration keeps agreed check-ins and the mentor's places and messages.
