---
"hephaestus": patch
---

A GitHub sync now waits for an answer as long as you configure.
Before, a call to GitHub ended when GitHub sent nothing for 135 seconds, also if `GITHUB_SYNC_GRAPHQL_TIMEOUT`, `GITHUB_SYNC_EXTENDED_GRAPHQL_TIMEOUT` or `GITHUB_SYNC_BACKFILL_GRAPHQL_TIMEOUT` was longer.
