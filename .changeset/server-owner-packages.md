---
"hephaestus": patch
---

The upgrade updates the saved deliveries between parts of the server to the new server packages. Pending deliveries, such as a review to start or an email to send, resume when every role runs the new release. Nothing changes in the app.

**Operators:** Stop every role for the upgrade. Run the migration before starting the new release. A server of the previous release that still runs after the migration saves deliveries under names that the new release cannot read. Reviews, notification emails and the cleanup after a disconnected provider can then stay pending.
