#### 🔴 Stop every role before Activity takes its waiting events

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, verify the database backup, run the migration, then start every role on the new release.

Hephaestus now writes an activity in the same transaction as its change.
The migration writes the activities that still wait as stored events, and removes those events.
It writes no activity that the server would refuse, such as one for a workspace that is gone, for a repository that the workspace does not follow, or for an erased person.
If one activity is missing after that, the migration stops, and this step changes nothing.
An older server would store new events that the new release does not read.
To return to the previous release, restore the verified database backup from before the migration.
