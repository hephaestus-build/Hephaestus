---
---

A ready pull request no longer runs the numbered server integration shards and the database tests. The merge group runs them on the merged result, and `ci:full` still runs them on the pull request. This changes only CI, so no release behavior changes.
