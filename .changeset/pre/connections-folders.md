---
"hephaestus": patch
---

The upgrade updates the saved deliveries about connections to the new names of their server classes. Pending cleanups at a provider resume when every role runs the new release. Nothing changes in the app.

**Operators:** Stop every role for the upgrade. Run the migration before starting the new release. A server of the previous release that still runs after the migration saves deliveries under names that the new release cannot read. The cleanup after a disconnected or changed connection can then stay pending. Some logger names change too.
