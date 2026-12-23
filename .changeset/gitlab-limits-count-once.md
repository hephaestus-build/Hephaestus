---
"hephaestus": patch
---

The new metric `gitlab_limits_received_total` counts each limit that GitLab sends once, except for the calls that check a token.
It replaces the category `rate_limited` of `gitlab_sync_errors_total`, which left out all REST calls and most GraphQL calls.
A call that waits for an earlier limit does not count.
