#### 🔴 Stop every role before changing the review queue

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role and verify the database backup before the migration.

The migration moves pending reviews and their retry times to the new queue.
It adds the workflow selections, review targets, evidence references and model call receipts.
It also changes the order in which the server erases personal data.

While every role stays stopped, [transfer the review history](https://docs.hephaestus.build/admin/upgrade#transfer-review-history-to-object-storage).
Then [convert the stored workflows](https://docs.hephaestus.build/admin/upgrade#convert-stored-workflows).
Keep the backup until you have checked the retained history, pending reviews and workflow conversion report.
To return to the previous release, restore the backup before starting the previous server.
