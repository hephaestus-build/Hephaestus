---
"hephaestus": patch
---

A push that arrives after a sync no longer replaces the message, the dates and the file count of a commit that Hephaestus already knows. If Hephaestus already read the files from Git, a GitLab push no longer adds the same files again. A GitLab push also no longer names the author of a commit as its committer. The committer stays empty until the sync reads it from GitLab. A committer that an earlier release stored from a push stays.
