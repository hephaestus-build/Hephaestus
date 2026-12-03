#### 🔴 Stop every role before compositions keep their trace apart from their inputs

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

The migration moves two lists out of each composition's retained inputs into their own columns. They are the tool trace and the captures that the inputs hold. A server of the previous release still reads and writes both inside the inputs. It would not see the captures that a new server records at the seal. An erasure of those captures then could not stop its composition. It would also not see the trace that a new server writes.

The migration rewrites each basis that holds a trace or a list of captures. Before the window, check the free disk space of the database. The migration can need about twice the stored size of these bases, plus the write-ahead log of the update. `diagnosis.review_composition_basis_sizes()` gives the stored size of each basis.
