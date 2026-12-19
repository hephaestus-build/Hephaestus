---
"hephaestus": patch
---

GitLab issue and merge request history backfills finish as soon as the last page is read, even when a resumed backfill finds no more items. An incomplete page from GitLab no longer ends a backfill early. An issue or merge request that cannot be stored is no longer lost: the repository shows a sync error, the backfill goes on with the rest of history, and it reads that item again before history completes.
