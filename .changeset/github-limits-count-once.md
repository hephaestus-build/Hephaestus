---
"hephaestus": patch
---

The new metric `github_limits_received_total` counts each limit that GitHub sends to a REST call of a sync or of a token check, once.
The metric `github_sync_errors_total` with the category `rate_limited` counts each limit that GitHub sends to a GraphQL call, once. Before, it left out each GraphQL call that waited and then succeeded.
A call that waits for an earlier limit does not count.
