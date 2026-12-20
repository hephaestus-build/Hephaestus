#### 🔴 Stop every role before changing how GitLab numbers identify work

- **When:** in the window
- **Action:** Stop every role, take a database dump and run the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Start all roles on the new version.

The old server requires one row per repository, item type and number.
The new server keeps the old row and gives a replacement its own row.
The two versions cannot write to the same schema.

To go back, stop all roles and [restore the pre-upgrade backup](https://docs.hephaestus.build/admin/upgrade#rollback).
Changing the images alone leaves the new schema in place.
Once two rows share a repository, type and number, the old unique key cannot cover both rows.
Restore the backup or repair the database on the new version. Never delete history to restore the key.
