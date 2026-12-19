#### 🔴 Stop every role before the server packages move

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

This release moves server classes to new packages.
The migration rewrites the saved deliveries in the `event_publication` table to the new event and listener names.
A server of the previous release that still runs after the migration writes deliveries with the old names.
The new release cannot read these names, so it never delivers them.
Then an account export stays pending, and a failed account deletion leaves no record for erasure recovery.
This applies to every package move in the release.
