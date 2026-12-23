---
"hephaestus": patch
---

A workspace that an admin suspended follows its GitHub App installation. If you rename the GitHub account, or add or remove repositories, Hephaestus applies the change at once.

When an admin resumes a GitHub workspace, Hephaestus starts its sync. For a GitHub App installation, the sync first reads the repositories of the installation again. A GitLab workspace syncs too, unless its last successful sync finished within `SYNC_COOLDOWN_MINUTES`.
