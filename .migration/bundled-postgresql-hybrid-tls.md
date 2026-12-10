#### 🔴 Stop every role while the bundled PostgreSQL rebuilds its indexes

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades) outside the busy hours, and wait for the index rebuild in phase 2.

The bundled PostgreSQL image moves from Debian 12 to Debian 13. Its glibc sorts text with another version, so the image rebuilds the indexes of each database before PostgreSQL accepts connections. [Index rebuild after a PostgreSQL image change](https://docs.hephaestus.build/admin/upgrade#index-rebuild) gives the time it takes, the free space it needs and the check. An external PostgreSQL is not changed.
