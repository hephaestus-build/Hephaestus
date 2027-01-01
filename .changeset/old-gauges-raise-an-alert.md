---
"hephaestus": minor
---

An alert now tells operators when a count on connections, provider events or removals at a provider is old. While a server cannot read a count from the database, its gauge keeps the last value. The new gauge `integration_gauge_read_timestamp_seconds` shows when each server last read it. The new alert `HephaestusConnectionGaugesUnsampled` fires after 15 minutes without a good read, and the runbook shows where to look until the reads work.
