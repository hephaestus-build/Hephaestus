---
"hephaestus": patch
---

GitHub backfill retries incomplete reads of pull request reviews and comments before it marks the history as complete. Scheduled backfill also checks repositories that it marked as complete before this change. If GitHub cannot find a pull request or refuses access to it, the server logs the pull request number and continues.
