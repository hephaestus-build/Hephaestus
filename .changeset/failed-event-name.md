---
"hephaestus": minor
---

An event that Hephaestus stopped trying to handle now has one name everywhere: failed event. The API and the admin guide called it a dead letter. The metric and the alert called it poison.

**Operators:** Change your own dashboards, alert rules and scripts before the upgrade. The metric `integration_consumer_poison_total` is now `integration_inbox_failed_events_total`, and the alert `HephaestusConsumerPoison` is now `HephaestusInboxFailedEvent`. The API paths of the dead letters are now `/admin/failed-events` and `/workspaces/{workspaceSlug}/failed-events`.
