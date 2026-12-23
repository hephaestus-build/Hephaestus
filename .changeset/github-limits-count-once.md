---
"hephaestus": patch
---

The new metric `github_limits_received_total` counts each limit that GitHub sends to a sync, a token check, feedback or a conversation, once.
It replaces the category `rate_limited` of `github_sync_errors_total`, which left out most REST calls and each GraphQL call that waited and then succeeded.
A call that waits for an earlier limit does not count.
