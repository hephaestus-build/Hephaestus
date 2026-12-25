---
"hephaestus": patch
---

On GitLab, Hephaestus now also asks who wrote the commits that arrived after the correction of commit links was set up. A commit whose email Hephaestus cannot match is then linked to its author when GitLab names an account. `commit_identity_pending` rises after the upgrade and after a push with a new author email that Hephaestus cannot match, and falls as GitLab answers. If you set `config.commitIdentityResolutionEnabled: false`, these commits stay without a link.
