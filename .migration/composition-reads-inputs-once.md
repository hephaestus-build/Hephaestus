#### 🔴 Stop every role before compositions keep their trace apart from their inputs

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

The migration moves the tool trace of each feedback composition, and the list of captures that its retained inputs hold, out of the inputs into columns of their own. A server of the previous release still reads and writes both inside the inputs. Beside the new release, it would not see the captures that a new server's seal records, so an erasure of those captures could not stop its composition. It would also not see the trace that a new server writes.
