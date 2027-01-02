---
"hephaestus": patch
---

Integrations checks sync status once a minute when idle and every 5 seconds during a sync. When a check sees a newly finished sync, the page refreshes its results.

**Operators:** The alert `HephaestusSyncNotificationsFailing` is gone, because the server no longer sends sync notifications. The metrics `integration_sync_push_messages_total`, `integration_sync_sse_events_total`, `integration_sync_sse_subscribers` and `integration_sync_sse_subscriptions_total` are gone too. Remove them from your own dashboards and alert rules.
