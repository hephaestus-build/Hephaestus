---
"hephaestus": patch
---

One job now links the people of GitHub commits to their accounts: the correction of commit links. Before, the GitHub sync did this too, without a record of what it changed. A new author, committer or co-author gets the link when the job next asks GitHub, and `commit_identity_change` records each change. `commit_identity_pending` rises after the upgrade and falls as GitHub answers. If you set `config.commitIdentityResolutionEnabled: false`, a new commit gets a link only if Hephaestus already knows the account. To undo a link on GitHub, first end the question about the email, as [Correct commit links](https://docs.hephaestus.build/admin/correct-commit-links#undo) says.

Hephaestus no longer asks GitHub for the signature, the check status and the organization of a commit, because nothing showed them.
