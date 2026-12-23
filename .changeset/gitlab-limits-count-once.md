---
"hephaestus": patch
---

The new metric `gitlab_limits_received_total` counts each limit that GitLab sends to a REST call, except the calls that check a token.
The metric `gitlab_sync_errors_total` with the category `rate_limited` now counts each limit that GitLab sends to a GraphQL call once. Before, it left out most of them.
A call that waits for an earlier limit does not count.
