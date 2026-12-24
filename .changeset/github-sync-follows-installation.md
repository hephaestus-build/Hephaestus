---
"hephaestus": patch
---

Each sync of a workspace that uses the GitHub App now first reads which repositories the App can access. If the App lost or gained a repository on GitHub and the event about it was missed, the next sync corrects the workspace. If GitHub names no repository at all, the workspace keeps its repositories, and the sync shows a warning. Until now, only a server start, a new connection, or the end of a suspension did that.
