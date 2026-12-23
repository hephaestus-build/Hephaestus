#### 🔴 Update copied alert rules and dashboards for the gauges of connections

- **When:** after the upgrade
- **Action:** Update each copied alert rule, dashboard or query that uses one of the names below. Do nothing if you use only the rules and dashboards of the release.

| Before | After |
| --- | --- |
| The alert `HephaestusProviderEventBacklogUnsampled` | `HephaestusConnectionGaugesUnsampled`, which also covers the gauges for connection problems and for removals at a provider |
| The counter `integration_consumer_backlog_sampler_failures_total`, or `integration_inbox_backlog_sampler_failures_total` if you already changed the prefix | The gauge `integration_gauge_read_timestamp_seconds`, with the label `gauge`. It holds the time of the last good read on each server |
| The gauge `outline_webhook_subscription_unrouted` | No replacement |

The gauges have no value on a new server until its first read. A rule that treats an absent value as a problem can therefore fire at a start.
