---
"hephaestus": patch
---

After a restore from a backup, erasure now also cleans up the public issue of a report that was published after the backup. Before, the cleanup did not include that issue. If Hephaestus cannot reach the public repository, the cleanup waits. After 30 days, it appears in **Needs action** with the repository and a marker to find the issue.
