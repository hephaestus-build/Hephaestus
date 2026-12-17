#### 🔴 Stop every role before team projects have their own work end

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

The new release lets a workspace admin end one team project's work earlier than the default project end. A server of the previous release does not read that end: work submitted to it would be kept until the default project end. Its journal also cannot read the privacy fact of such a change. So no server of the previous release may run beside the new one.
