---
"hephaestus": patch
---

A GitHub sync now waits for an answer as long as you configure.
Before, a call to GitHub ended when GitHub sent nothing for 135 seconds, also if `HEPHAESTUS_SYNC_GRAPHQL_TIMEOUT`, `HEPHAESTUS_SYNC_EXTENDED_GRAPHQL_TIMEOUT` or `HEPHAESTUS_SYNC_BACKFILL_TIMEOUT` was longer.
