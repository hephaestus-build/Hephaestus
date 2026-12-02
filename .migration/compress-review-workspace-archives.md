#### 🔴 Stop every role before the review workspace protocol changes

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role and remove the old sandbox claims before starting the new release.

The new server sends compressed review workspace archives. Its review agents require the new protocol. The stopped upgrade clears the old agents so that each server and agent use the same protocol.
