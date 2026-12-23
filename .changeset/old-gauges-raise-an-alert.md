---
"hephaestus": minor
---

An alert now tells operators when a count on connections, provider events or removals at a provider is old. While a server cannot read a count from the database, its gauge keeps the last value. The new gauge `integration_gauge_read_timestamp_seconds` shows when each server last read it. The new alert `HephaestusConnectionGaugesUnsampled` fires after 15 minutes without a good read, and the runbook shows where to look until the reads work.

**Operators:** if you copied the alert rules, replace `HephaestusProviderEventBacklogUnsampled` with `HephaestusConnectionGaugesUnsampled`. The counter `integration_consumer_backlog_sampler_failures_total` and the gauge `outline_webhook_subscription_unrouted` are gone. These gauges have no value until the first read of a new server.
