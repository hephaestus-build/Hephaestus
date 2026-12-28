#### 🔴 Stop every role before posted comments stay as written

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration deletes the waiting deliveries to a listener that the new release does not have.
A server of the previous release can write such a delivery again. No server of the new release can complete it, and the alert for overdue deliveries would report it.

The migration changes no comment and no feedback. Its rollback does not restore the deleted deliveries.
