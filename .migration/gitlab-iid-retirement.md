#### 🔴 Stop every role before changing how GitLab numbers identify work

- **When:** in the window
- **Action:** Stop every role, take a database dump and run the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Start all roles on the new version.

The old server requires one row per repository, item type and number.
The new server keeps the old row and gives a replacement its own row.
The two versions cannot write to the same schema.

To go back, stop all roles again. The rollback first restores the old unique key.
If two rows already share a repository, type and number, this step fails and leaves the new schema in place.
Restore the dump or repair forward. Never delete history to restore the key.
