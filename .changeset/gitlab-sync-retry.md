---
"hephaestus": patch
---

If a GitLab sync cannot store an issue or merge request, the next sync can read it again even if it has not changed. The sync job shows a warning.

Each server runs at most two GitLab jobs at a time. This limit includes manual syncs and backfills.
