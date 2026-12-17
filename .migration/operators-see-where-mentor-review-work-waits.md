#### 🔴 Stop every role before a review job holds no producer until its seal chooses one

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

The migration lets a review job hold no producer. The new server stores no producer for a job until its seal chooses one, and it keeps none for a scan or a trial. A server of the previous release compares the producer with `LEGACY` and reads an empty producer as a choice of another producer. It then skips the composition of that job. No server of the previous release may run beside the new one.
