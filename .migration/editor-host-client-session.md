#### 🔴 Stop every role before the editor host grant store goes

- **When:** in the window
- **Action:** Scale every server role to zero, then start the new release.

This release removes the `host_grant` person-data store and drops its table.
The upgrade removes that store from every open erasure request.
A server of the previous release fails a request that does not name the store.
If both releases run at once, an open erasure can fail. Select **Resume** on such a request after the upgrade.
No release wrote a row to the `host_grant` table, so the migration loses no data.
