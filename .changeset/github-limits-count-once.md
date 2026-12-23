---
"hephaestus": patch
---

The metric `github_sync_errors_total` with the category `rate_limited` now counts each limit that GitHub sends to a GraphQL call, or to a REST call that reads access or the name of a repository, once.
Before, it left out most of these REST calls and each GraphQL call that waited and then succeeded.
A call that waits for an earlier limit does not count.
