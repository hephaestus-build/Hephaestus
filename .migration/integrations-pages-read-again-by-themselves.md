#### 🔴 Remove the sync notification metrics from your own monitoring

- **When:** after the upgrade
- **Action:** Remove the four `integration_sync_push_*` and `integration_sync_sse_*` metrics from your own dashboards and alert rules.

The server no longer sends sync notifications.
These metrics are gone:

- `integration_sync_push_messages_total`
- `integration_sync_sse_events_total`
- `integration_sync_sse_subscribers`
- `integration_sync_sse_subscriptions_total`

The chart no longer has the alert `HephaestusSyncNotificationsFailing`.
