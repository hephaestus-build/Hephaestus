---
"hephaestus": patch
---

After a restore from a backup, erasure now also cleans up a public issue that a report got after the backup. It reads the public repository that is set when the erasure runs. If the reporter made that issue private, the cleanup finds it in the private repository. If Hephaestus cannot reach a repository that the cleanup must read, the cleanup waits. After 30 days, it appears in **Needs action** with the repository and a marker to find the issue.
