---
"hephaestus": patch
---

GitHub and GitLab commit processing no longer attributes a commit to an erased person again. It stores them as no author, committer or contributor, and a commit that names them keeps the text that the erasure removed. Commit links and text that an earlier release stored again are not repaired by this change.
