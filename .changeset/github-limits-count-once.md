---
"hephaestus": patch
---

The new metric `github_limits_received_total` counts once each limit that GitHub sends to a REST call.
These are the calls of a sync, a token check, product feedback and the contributors page.
It also counts once each limit on the request for an access token of the GitHub App.
The metric `github_sync_errors_total` with the category `rate_limited` counts each limit that GitHub sends to a GraphQL call, once. Before, it left out each GraphQL call that waited and then succeeded.
A call that waits for an earlier limit does not count.
