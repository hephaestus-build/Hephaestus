#### 🔴 Stop every role before the privacy journal records course end changes

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

The new release records each course end change as a privacy fact, so a restore of an older backup can set it again. A server of the previous release that changes a course end records no fact, so a restore could not set that change again. A server of the previous release also cannot read the new fact, and its journal retry fails on it. So no server of the previous release may run beside the new one.
