---
"hephaestus": minor
---

Everything about connections has one set of names, from the API to the database. The API, metrics, alerts and tables that had an old name changed. The page **Provider removals** is now **Provider resource cleanup**: Hephaestus removes the webhooks and access that it created at a provider and no longer needs.

**Operators:** Stop every role for the upgrade and run the migration before you start the new release. Before the window, change your own dashboards, alert rules and scripts that use a metric, an alert or an API path of connections. The alert `HephaestusProviderRemovalNeedsConfirmation` is now `HephaestusProviderResourceCleanupNeedsConfirmation`. The upgrade notes list each name.
