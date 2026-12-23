#### 🔴 Stop old webhook workers before the first upgrade

- **When:** before the window, in the window
- **Action:** Set `server.inboxClaimers` to `0` on the old release. Wait for all old workers to stop. Restore the previous value when you deploy the new release.

Old workers select events by provider. They can mark an event complete even when they lack the handler for its event type.
With zero workers, the inbox keeps accepted deliveries in the queue.
Check that the [age of waiting events](https://docs.hephaestus.build/admin/webhook-ingestion-operations#when-an-event-waits-for-a-handler) falls after the upgrade.
