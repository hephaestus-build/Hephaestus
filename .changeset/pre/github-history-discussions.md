---
"hephaestus": patch
---

GitHub backfill retries incomplete reads of pull request reviews and comments before it marks the history as complete. Scheduled backfill also checks repositories that it marked as complete before this change. A scan can finish with a partial discussion if GitHub refuses the request, cannot find the pull request or the read ends with a warning. The server logs the pull request number.
