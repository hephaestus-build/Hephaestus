#### 🔴 Remove the sync setting for server startup

- **When:** before the window
- **Action:** Remove `config.sync.runOnStartup` from your Helm site file. The chart rejects the key even when its value is `false`.

Remove `SYNC_RUN_ON_STARTUP` and `HEPHAESTUS_SYNC_RUN_ON_STARTUP` from the server environment and `hephaestus.sync.run-on-startup` from server configuration if you set them.
The server continues waiting jobs. If it missed one or more scheduled syncs, it requests one sync for the connection.
